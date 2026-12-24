package com.nuvio.app.music

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.stringResource

/** False while Data saver is saving: module pictures are then left out and the category icon stands in. */
internal val LocalStoreImages = compositionLocalOf { true }

private fun storeToneColors(tone: MusicStoreTone): Pair<Color, Color> = when (tone) {
    MusicStoreTone.GREEN -> Color(0xFF1F3B2C) to Color(0xFF69F0AE)
    MusicStoreTone.AMBER -> Color(0xFF3E2D15) to Color(0xFFFFB340)
    MusicStoreTone.BLUE -> Color(0xFF16283F) to Color(0xFF7CB8FF)
    MusicStoreTone.PINK -> Color(0xFF3A1730) to Color(0xFFFF8AD8)
    MusicStoreTone.NEUTRAL -> Color(0xFF2A2A2D) to Color(0xFFB8B8BE)
}

// ---- header ----

/** The round back button, drawn like the Settings page's. */
@Composable
internal fun StoreBackButton(description: String, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    Box(
        Modifier
            .size(44.dp)
            .clip(CircleShape)
            .background(if (focused) Color.White else MusicPalette.surfaceRaised)
            .border(2.dp, if (focused) Color.White else MusicPalette.border, CircleShape)
            .onFocusChanged { focused = it.isFocused }
            .semantics { role = Role.Button }
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            Icons.AutoMirrored.Filled.ArrowBack,
            contentDescription = description,
            tint = if (focused) MusicPalette.background else Color.White,
            modifier = Modifier.size(22.dp)
        )
    }
}

/** The page title row: back button, big title and a muted line under it. */
@Composable
internal fun StoreTitleRow(title: String, subtitle: String, backDescription: String, onBack: () -> Unit) {
    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        StoreBackButton(backDescription, onBack)
        Column(Modifier.weight(1f)) {
            Text(
                text = title,
                color = MusicPalette.text,
                fontFamily = MusicDisplay,
                fontSize = 32.sp,
                lineHeight = 34.sp,
                letterSpacing = (-1.2).sp,
                fontWeight = FontWeight.ExtraBold
            )
            Text(text = subtitle, color = MusicPalette.textMuted, fontSize = 13.sp)
        }
    }
}

// ---- search ----

/** The search field, drawn like the Settings page's. */
@Composable
internal fun StoreSearchField(query: String, onChange: (String) -> Unit, hint: String, clear: String) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .clip(RoundedCornerShape(musicCorner(26.dp)))
            .background(MusicPalette.surfaceRaised)
            .padding(start = 16.dp, end = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Icon(
            Icons.Default.Search,
            contentDescription = null,
            tint = MusicPalette.textSecondary,
            modifier = Modifier.size(22.dp)
        )
        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
            if (query.isEmpty()) {
                Text(text = hint, color = MusicPalette.textSecondary, fontSize = 16.sp)
            }
            BasicTextField(
                value = query,
                onValueChange = onChange,
                singleLine = true,
                textStyle = TextStyle(color = MusicPalette.text, fontSize = 16.sp),
                cursorBrush = SolidColor(MusicPalette.accent),
                modifier = Modifier
                    .fillMaxWidth()
                    .semantics { contentDescription = hint }
            )
        }
        if (query.isNotEmpty()) {
            Box(
                Modifier
                    .size(44.dp)
                    .clip(CircleShape)
                    .semantics {
                        role = Role.Button
                        contentDescription = clear
                    }
                    .clickable { onChange("") },
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    Icons.Default.Close,
                    contentDescription = null,
                    tint = MusicPalette.text,
                    modifier = Modifier.size(20.dp)
                )
            }
        }
    }
}

// ---- small pieces ----

/** A short line with a small icon, for the store's quiet status lines. */
@Composable
internal fun StoreSmallNote(text: String, modifier: Modifier = Modifier) {
    Row(
        modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Icon(
            Icons.Default.Info,
            contentDescription = null,
            tint = MusicPalette.textMuted,
            modifier = Modifier.size(14.dp)
        )
        Text(text = text, color = MusicPalette.textMuted, fontSize = 12.sp, lineHeight = 16.sp)
    }
}

/** A small tinted pill of text. */
@Composable
internal fun StoreTag(text: String, fill: Color, ink: Color, modifier: Modifier = Modifier) {
    Text(
        text = text,
        color = ink,
        fontSize = 11.sp,
        fontWeight = FontWeight.SemiBold,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier
            .clip(RoundedCornerShape(50))
            .background(fill)
            .padding(horizontal = 9.dp, vertical = 3.dp)
    )
}

/** A flair the module's maker wrote, in the colour its words suggest. */
@Composable
internal fun StoreFlairPill(text: String) {
    val (fill, ink) = storeToneColors(MusicStoreLogic.toneOf(text))
    StoreTag(text, fill, ink)
}

/** "Works now" or "Needs a newer version of Nuvio", from the catalog's compatibility value. */
@Composable
internal fun StoreCompatBadge(compatibility: MusicModuleCompatibility) {
    if (compatibility == MusicModuleCompatibility.WORKS_NOW) {
        val (fill, ink) = storeToneColors(MusicStoreTone.GREEN)
        StoreTag(stringResource(Res.string.music_modules_catalog_works), fill, ink)
    } else {
        val (fill, ink) = storeToneColors(MusicStoreTone.AMBER)
        StoreTag(stringResource(Res.string.music_modules_needs_newer), fill, ink)
    }
}

/** A row of the module's flairs that scrolls sideways instead of wrapping. Nothing when there are none. */
@Composable
internal fun StoreFlairRow(flairs: List<String>) {
    if (flairs.isEmpty()) return
    Row(
        Modifier.horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        flairs.forEach { StoreFlairPill(it) }
    }
}

/** The module's picture, or its category's icon when it has none, the picture fails or Data saver is saving. */
@Composable
internal fun StoreIcon(icon: String?, category: String, size: Dp, modifier: Modifier = Modifier) {
    val images = LocalStoreImages.current
    val corner = size * 0.28f
    if (icon != null && images) {
        MusicArtwork(
            url = icon,
            modifier = modifier.size(size),
            cornerRadius = corner,
            iconSize = size * 0.45f,
            artworkPx = 192,
        )
    } else {
        Box(
            modifier
                .size(size)
                .clip(RoundedCornerShape(corner))
                .background(MusicPalette.surfaceFocused),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                moduleCategoryIcon(category),
                contentDescription = null,
                tint = MusicPalette.text,
                modifier = Modifier.size(size * 0.5f)
            )
        }
    }
}

/**
 * The Add button. It reads Add, Adding… (with a small spinner), Added, Update or Try again, and only the states
 * that do something can be pressed. [name] is spoken with the label.
 */
@Composable
internal fun StoreAddButton(
    state: MusicStoreAddState,
    name: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var focused by remember { mutableStateOf(false) }
    val primary = state == MusicStoreAddState.ADD || state == MusicStoreAddState.UPDATE || state == MusicStoreAddState.RETRY
    val background by animateColorAsState(
        targetValue = when {
            primary -> MusicPalette.text
            focused -> MusicPalette.surfaceFocused
            else -> MusicPalette.surfaceRaised
        },
        animationSpec = motionTween(200),
        label = "storeAddBackground"
    )
    val contentColor = when {
        primary -> MusicPalette.background
        state == MusicStoreAddState.ADDED -> MusicPalette.textSecondary
        else -> MusicPalette.text
    }
    val label = stringResource(
        when (state) {
            MusicStoreAddState.ADD -> Res.string.music_modules_install
            MusicStoreAddState.ADDING -> Res.string.music_modules_installing
            MusicStoreAddState.ADDED -> Res.string.music_modules_catalog_added_already
            MusicStoreAddState.UPDATE -> Res.string.music_modules_update
            MusicStoreAddState.RETRY -> Res.string.music_mstore_retry
        }
    )
    val pressable = state != MusicStoreAddState.ADDING && state != MusicStoreAddState.ADDED
    Row(
        modifier
            .heightIn(min = 44.dp)
            .animateContentSize(animationSpec = motionTween(200))
            .clip(RoundedCornerShape(50))
            .background(background)
            .border(2.dp, if (focused) MusicPalette.accent else Color.Transparent, RoundedCornerShape(50))
            .onFocusChanged { focused = it.isFocused }
            .semantics {
                role = Role.Button
                contentDescription = "$label, $name"
            }
            .clickable(enabled = pressable, onClick = onClick)
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally)
    ) {
        when (state) {
            MusicStoreAddState.ADDING -> CircularProgressIndicator(
                color = contentColor,
                strokeWidth = 2.dp,
                modifier = Modifier.size(16.dp)
            )
            MusicStoreAddState.ADDED -> Icon(
                Icons.Default.Check,
                contentDescription = null,
                tint = contentColor,
                modifier = Modifier.size(18.dp)
            )
            else -> Unit
        }
        Text(
            text = label,
            color = contentColor,
            fontSize = 14.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

// ---- cards ----

/** "By Maker · Version 1.2", with the category first when [category] is given. Parts that are missing are left out. */
@Composable
internal fun storeByline(item: MusicStoreItem, showCategory: Boolean): String {
    val parts = listOfNotNull(
        if (showCategory) stringResource(moduleCategoryText(item.category)) else null,
        item.author?.let { stringResource(Res.string.music_modules_detail_by, it) },
        item.version?.let { stringResource(Res.string.music_modules_detail_version, it) },
    )
    return parts.joinToString(" · ")
}

/**
 * One module in a list: picture, name, byline and the Add button, then its short description, whether it works in
 * this version, its flairs and, when the last try failed, why in plain words. Tap the card for its details.
 */
@Composable
internal fun StoreModuleCard(
    item: MusicStoreItem,
    state: MusicStoreAddState,
    problem: MusicModuleProblem?,
    showCategory: Boolean,
    onOpen: () -> Unit,
    onAdd: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(musicCorner(24.dp))
    Column(
        modifier
            .fillMaxWidth()
            .clip(shape)
            .background(MusicPalette.surface)
            .border(2.dp, if (focused) MusicPalette.accent else Color.Transparent, shape)
            .onFocusChanged { focused = it.isFocused }
            .clickable(onClick = onOpen)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            StoreIcon(item.icon, item.category, 52.dp)
            Column(Modifier.weight(1f)) {
                Text(
                    text = item.name,
                    color = MusicPalette.text,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = (-0.3).sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                val byline = storeByline(item, showCategory)
                if (byline.isNotEmpty()) {
                    Text(
                        text = byline,
                        color = MusicPalette.textSecondary,
                        fontSize = 13.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            StoreAddButton(state = state, name = item.name, onClick = onAdd)
        }
        if (item.description.isNotBlank()) {
            Text(
                text = item.description,
                color = MusicPalette.textSecondary,
                fontSize = 13.sp,
                lineHeight = 18.sp,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            StoreCompatBadge(item.compatibility)
        }
        StoreFlairRow(item.flairs)
        if (!item.worksNow) {
            Text(
                text = stringResource(Res.string.music_mstore_needs_newer_why),
                color = MusicPalette.textMuted,
                fontSize = 12.sp,
                lineHeight = 16.sp
            )
        }
        if (problem != null) {
            Text(
                text = stringResource(moduleProblemText(problem)),
                color = MusicPalette.accentCoral,
                fontSize = 13.sp,
                lineHeight = 18.sp
            )
        }
    }
}

/** A compact pack card for the sideways row of essentials. */
@Composable
internal fun StoreEssentialCard(
    item: MusicStoreItem,
    state: MusicStoreAddState,
    onOpen: () -> Unit,
    onAdd: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(musicCorner(24.dp))
    Column(
        modifier
            .width(250.dp)
            .clip(shape)
            .background(MusicPalette.surface)
            .border(2.dp, if (focused) MusicPalette.accent else Color.Transparent, shape)
            .onFocusChanged { focused = it.isFocused }
            .clickable(onClick = onOpen)
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            StoreIcon(item.icon, item.category, 46.dp)
            Column(Modifier.weight(1f)) {
                Text(
                    text = item.name,
                    color = MusicPalette.text,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = (-0.3).sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = storeByline(item, showCategory = false),
                    color = MusicPalette.textSecondary,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        Text(
            text = item.description,
            color = MusicPalette.textSecondary,
            fontSize = 12.sp,
            lineHeight = 16.sp,
            minLines = 2,
            maxLines = 3,
            overflow = TextOverflow.Ellipsis
        )
        StoreCompatBadge(item.compatibility)
        StoreAddButton(state = state, name = item.name, onClick = onAdd, modifier = Modifier.fillMaxWidth())
    }
}

/** The line that says what just finished, read out when it appears. */
@Composable
internal fun StoreNoticeCard(notice: MusicStoreNotice, onDismiss: () -> Unit, modifier: Modifier = Modifier) {
    val text = notice.arg?.let { stringResource(notice.res, it) } ?: stringResource(notice.res)
    val shape = RoundedCornerShape(musicCorner(22.dp))
    Text(
        text = text,
        color = if (notice.problem) MusicPalette.accentCoral else MusicPalette.text,
        fontSize = 14.sp,
        lineHeight = 19.sp,
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(MusicPalette.surfaceRaised)
            .border(1.dp, MusicPalette.border, shape)
            .semantics { liveRegion = LiveRegionMode.Polite }
            .clickable(onClick = onDismiss)
            .padding(horizontal = 18.dp, vertical = 14.dp)
    )
}
