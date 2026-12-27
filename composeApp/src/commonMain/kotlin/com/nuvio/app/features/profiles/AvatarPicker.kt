package com.nuvio.app.features.profiles

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nuvio.app.core.ui.NuvioAsyncImage
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.stringResource

private const val ALL = "all"

/** Pictures by topic, big enough to tell apart, and a button for those who can't decide. */
@Composable
internal fun AvatarPicker(
    avatars: List<AvatarCatalogItem>,
    selectedAvatarId: String?,
    onAvatarSelected: (AvatarCatalogItem) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (avatars.isEmpty()) return
    val groups = remember(avatars) { listOf(ALL) + avatars.map { it.category.trim().lowercase() }.filter { it.isNotEmpty() }.distinct() }
    var chosen by rememberSaveable { mutableStateOf(ALL) }
    val group = chosen.takeIf { it in groups } ?: ALL
    val shown = remember(avatars, group) { if (group == ALL) avatars else avatars.filter { it.category.trim().equals(group, ignoreCase = true) } }
    val spacing = 12.dp
    val minAvatarSize = 82.dp
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            GroupChip(stringResource(Res.string.avatar_group_surprise), selected = false, filled = true) {
                (shown.filter { it.id != selectedAvatarId }.ifEmpty { shown }).randomOrNull()?.let(onAvatarSelected)
            }
            // One topic alone needs no choice.
            if (groups.size > 2) groups.forEach { name -> GroupChip(groupLabel(name), selected = name == group) { chosen = name } }
        }
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val columns = ((maxWidth + spacing) / (minAvatarSize + spacing)).toInt().coerceAtLeast(1)
            Column(verticalArrangement = Arrangement.spacedBy(spacing)) {
                shown.chunked(columns).forEach { row ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(spacing)) {
                        row.forEach { avatar ->
                            AvatarTile(
                                avatar = avatar,
                                modifier = Modifier.weight(1f).aspectRatio(1f),
                                isSelected = avatar.id == selectedAvatarId,
                                onClick = { onAvatarSelected(avatar) },
                            )
                        }
                        repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
            }
        }
    }
}

@Composable
private fun groupLabel(name: String): String = when (name) {
    ALL -> stringResource(Res.string.avatar_group_all)
    "anime" -> stringResource(Res.string.avatar_group_anime)
    "animation" -> stringResource(Res.string.avatar_group_animation)
    "tv" -> stringResource(Res.string.avatar_group_tv)
    "movie" -> stringResource(Res.string.avatar_group_movie)
    "gaming" -> stringResource(Res.string.avatar_group_gaming)
    "character" -> stringResource(Res.string.avatar_group_character)
    else -> name.replaceFirstChar { it.uppercase() }
}

@Composable
private fun GroupChip(text: String, selected: Boolean, filled: Boolean = false, onClick: () -> Unit) {
    Text(
        text = text,
        color = if (selected) Color(0xFF111111) else Color.White.copy(alpha = 0.86f),
        fontSize = 14.sp,
        fontWeight = FontWeight.SemiBold,
        maxLines = 1,
        modifier = Modifier
            .clip(CircleShape)
            .background(if (selected) Color.White else Color.White.copy(alpha = if (filled) 0.14f else 0.05f))
            .border(1.dp, Color.White.copy(alpha = if (selected) 0f else 0.16f), CircleShape)
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 9.dp),
    )
}

@Composable
private fun AvatarTile(avatar: AvatarCatalogItem, modifier: Modifier, isSelected: Boolean, onClick: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    val hovered by source.collectIsHoveredAsState()
    val pressed by source.collectIsPressedAsState()
    val size by animateFloatAsState(if (pressed) 0.95f else if (hovered) 1.06f else 1f, tween(140))
    val shape = RoundedCornerShape(20.dp)
    Box(
        modifier
            .graphicsLayer { scaleX = size; scaleY = size }
            .clip(shape)
            .background(lerp(Color(0xFF1C1C1F), avatar.bgColor?.let(::parseHexColor) ?: Color(0xFF3A3A3F), 0.55f))
            .border(if (isSelected) 3.dp else 1.dp, Color.White.copy(alpha = if (isSelected) 1f else if (hovered) 0.6f else 0.10f), shape)
            .hoverable(source)
            .semantics { contentDescription = avatar.displayName; selected = isSelected }
            .clickable(interactionSource = source, indication = null, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        avatarImageUrl(avatar)?.let { url ->
            NuvioAsyncImage(
                imageUrl = url,
                contentDescription = "",
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop,
            )
        }
        if (isSelected) {
            Box(Modifier.align(Alignment.BottomEnd).padding(7.dp).size(22.dp).clip(CircleShape).background(Color.White), contentAlignment = Alignment.Center) {
                Icon(Icons.Rounded.Check, contentDescription = null, tint = Color(0xFF111111), modifier = Modifier.size(15.dp))
            }
        }
    }
}
