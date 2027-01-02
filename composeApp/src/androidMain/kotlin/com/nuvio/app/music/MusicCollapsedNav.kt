package com.nuvio.app.music

import androidx.compose.animation.Crossfade
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.selected
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.filled.Radio
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.action_close
import nuvio.composeapp.generated.resources.compose_nav_home
import nuvio.composeapp.generated.resources.compose_nav_library
import nuvio.composeapp.generated.resources.compose_nav_search
import nuvio.composeapp.generated.resources.music_section_files
import nuvio.composeapp.generated.resources.music_settings_title
import nuvio.composeapp.generated.resources.music_shell_sections
import nuvio.composeapp.generated.resources.music_ui_sign_in_to_youtube_music
import org.jetbrains.compose.resources.stringResource

/** Height of the folded header row: a 48 dp button with 8 dp above and below. Pages keep this much clear at the top. */
internal val OrbHeaderInset = 64.dp

/** The icon of a Music section, shown on the orb while the section list is folded away. */
private fun sectionIcon(tab: MusicTab): ImageVector = when (tab) {
    MusicTab.SEARCH -> Icons.Default.Search
    MusicTab.LIBRARY -> Icons.Default.LibraryMusic
    MusicTab.LOCAL -> Icons.Default.FolderOpen
    MusicTab.RADIO -> Icons.Default.Radio
    else -> Icons.Default.Home
}

/** The name of a Music section, as the folded header and the open bar show it. */
@Composable
private fun sectionLabel(tab: MusicTab): String = when (tab) {
    MusicTab.SEARCH -> stringResource(Res.string.compose_nav_search)
    MusicTab.LIBRARY -> stringResource(Res.string.compose_nav_library)
    MusicTab.LOCAL -> stringResource(Res.string.music_section_files)
    MusicTab.RADIO -> "Radio"
    else -> stringResource(Res.string.compose_nav_home)
}

/**
 * The phone's top bar, folded into one round button like the navigation orb: it shows the section you are in, and
 * opens into the sections when you tap it. Opening is a small show of its own: the round button turns into a close
 * mark, the section's name swells and slips away, and a round icon for each section springs out of the button one
 * after another, the one you are in turning into a white pill with its name. Closing runs it back. Folded, nothing
 * sits across the top, so the page runs up under it; the account and settings buttons stay on the right.
 */
@Composable
internal fun MusicCollapsedHeader(
    selected: MusicTab,
    onSelect: (MusicTab) -> Unit,
    accountName: String?,
    accountAvatar: String?,
    onOpenAccount: () -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var open by remember { mutableStateOf(false) }
    val haptics = rememberMusicHaptics()
    val motion = LocalMotionScale.current
    val sectionsLabel = stringResource(Res.string.music_shell_sections)
    val closeLabel = stringResource(Res.string.action_close)
    val title = sectionLabel(selected)
    val tabs = MusicSectionTabs

    // one spring per section, started a beat apart, so they come out of the button in a row and go back the same way
    val appear = remember(tabs.size) { List(tabs.size) { Animatable(0f) } }
    LaunchedEffect(open) {
        coroutineScope {
            appear.forEachIndexed { i, a ->
                launch {
                    if (motion <= 0f) {
                        a.snapTo(if (open) 1f else 0f)
                    } else {
                        delay(if (open) i * 45L else (tabs.size - 1 - i) * 28L)
                        a.animateTo(
                            targetValue = if (open) 1f else 0f,
                            animationSpec = spring(
                                dampingRatio = if (open) 0.55f else 1f,
                                stiffness = if (open) 420f else 700f
                            )
                        )
                    }
                }
            }
        }
    }
    // the words swell as the bar opens or closes and settle back to their size
    val swell = remember { Animatable(1f) }
    var first by remember { mutableStateOf(true) }
    LaunchedEffect(open) {
        if (first) {
            first = false
            return@LaunchedEffect
        }
        if (motion > 0f) {
            swell.animateTo(1.28f, tween(130))
            swell.animateTo(1f, spring(dampingRatio = 0.45f, stiffness = 360f))
        }
    }
    val progress = (appear.firstOrNull()?.value ?: 0f).coerceIn(0f, 1f)
    val barShown = open || appear.any { it.value > 0.001f }

    Row(
        modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        OrbCircle(
            description = if (open) closeLabel else sectionsLabel,
            onClick = {
                haptics.play(MusicHapticCue.TOGGLE)
                open = !open
            }
        ) {
            // the icon turns as it changes into the close mark and back
            val turn = if (progress < 0.5f) progress * 2f else (1f - progress) * 2f
            Icon(
                if (progress > 0.5f) Icons.Default.Close else sectionIcon(selected),
                contentDescription = null,
                tint = MusicPalette.text,
                modifier = Modifier
                    .size(24.dp)
                    .graphicsLayer {
                        rotationZ = turn * 90f
                        val dip = 0.72f + 0.28f * abs(1f - turn)
                        scaleX = dip
                        scaleY = dip
                    }
            )
        }
        Box(Modifier.weight(1f).height(48.dp), contentAlignment = Alignment.CenterStart) {
            // the section's name: it grows and slips off to the left as the icons come out, and returns the same way
            if (progress < 0.98f) {
                Text(
                    text = title,
                    color = MusicPalette.text,
                    fontSize = 22.sp,
                    fontWeight = FontWeight.ExtraBold,
                    maxLines = 1,
                    modifier = Modifier.graphicsLayer {
                        alpha = (1f - progress * 1.4f).coerceIn(0f, 1f)
                        translationX = -progress * 36.dp.toPx()
                        scaleX = swell.value
                        scaleY = swell.value
                        transformOrigin = TransformOrigin(0f, 0.5f)
                    }
                )
            }
            if (barShown) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    tabs.forEachIndexed { index, tab ->
                        SectionOrb(
                            tab = tab,
                            label = sectionLabel(tab),
                            on = tab == selected,
                            swell = swell.value,
                            modifier = Modifier.graphicsLayer {
                                val a = appear[index].value
                                alpha = a.coerceIn(0f, 1f)
                                // each one comes out of the button on the left
                                translationX = -(1f - a) * (index * 44.dp.toPx() + 24.dp.toPx())
                                val scale = 0.45f + 0.55f * a
                                scaleX = scale
                                scaleY = scale
                                transformOrigin = TransformOrigin(0f, 0.5f)
                            },
                            onClick = {
                                haptics.play(MusicHapticCue.TAP)
                                open = false
                                onSelect(tab)
                            }
                        )
                    }
                }
            }
        }
        AnimatedVisibility(
            visible = !open,
            enter = fadeIn() + expandHorizontally(expandFrom = Alignment.End),
            exit = fadeOut(tween(90)) + shrinkHorizontally(shrinkTowards = Alignment.End)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OrbCircle(
                    description = accountName
                        ?: stringResource(Res.string.music_ui_sign_in_to_youtube_music),
                    onClick = onOpenAccount
                ) {
                    MusicProfileAvatar(Modifier.fillMaxSize())
                }
                OrbCircle(description = stringResource(Res.string.music_settings_title), onClick = onOpenSettings) {
                    Icon(
                        Icons.Default.Tune,
                        contentDescription = null,
                        tint = MusicPalette.text,
                        modifier = Modifier.size(22.dp)
                    )
                }
            }
        }
    }
}

/**
 * One section of the open bar: a round charcoal button with its icon. The section you are in is a white pill with its
 * icon and name in black, the name swelling in with the rest of the words.
 */
@Composable
private fun SectionOrb(
    tab: MusicTab,
    label: String,
    on: Boolean,
    swell: Float,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var focused by remember { mutableStateOf(false) }
    Row(
        modifier
            .height(44.dp)
            .animateContentSize()
            .clip(CircleShape)
            .background(if (on) Color.White else Color(0xF5202024))
            .border(2.dp, if (focused) MusicPalette.accent else Color.Transparent, CircleShape)
            .semantics {
                role = Role.Tab
                selected = on
                contentDescription = label
            }
            .onFocusChanged { focused = it.isFocused }
            .clickable(onClick = onClick)
            .padding(horizontal = if (on) 14.dp else 0.dp)
            .then(if (on) Modifier else Modifier.size(44.dp)),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center
    ) {
        Icon(
            sectionIcon(tab),
            contentDescription = null,
            tint = if (on) Color.Black else MusicPalette.text,
            modifier = Modifier.size(22.dp)
        )
        if (on) {
            Spacer(Modifier.width(7.dp))
            Text(
                text = label,
                color = Color.Black,
                fontSize = 15.sp,
                fontWeight = FontWeight.ExtraBold,
                maxLines = 1,
                modifier = Modifier.graphicsLayer {
                    scaleX = swell
                    scaleY = swell
                    transformOrigin = TransformOrigin(0f, 0.5f)
                }
            )
        }
    }
}

/** A round 48 dp button in the charcoal of the navigation orb, with no outline to draw a line across the page. */
@Composable
private fun OrbCircle(description: String, onClick: () -> Unit, content: @Composable () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    Box(
        Modifier
            .size(48.dp)
            .clip(CircleShape)
            .background(Color(0xF5202024))
            .border(2.dp, if (focused) MusicPalette.accent else Color.Transparent, CircleShape)
            .semantics {
                role = Role.Button
                contentDescription = description
            }
            .onFocusChanged { focused = it.isFocused }
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) { content() }
}

/** Room a page leaves at the bottom of its list so the last row clears the mini player it scrolls under. */
internal val LocalMusicListBottomInset = androidx.compose.runtime.compositionLocalOf { 0.dp }

/** The same soft shade turned upside down: dark at the bottom edge, easing to nothing above, behind the mini player. */
@Composable
internal fun MusicFooterFade(modifier: Modifier = Modifier, height: androidx.compose.ui.unit.Dp = 120.dp, strength: Float = 0.9f) {
    Spacer(
        modifier
            .fillMaxWidth()
            .height(height)
            .background(
                Brush.verticalGradient(
                    0f to Color.Transparent,
                    0.15f to Color.Black.copy(alpha = strength * 0.07f),
                    0.35f to Color.Black.copy(alpha = strength * 0.28f),
                    0.65f to Color.Black.copy(alpha = strength * 0.72f),
                    1f to Color.Black.copy(alpha = strength)
                )
            )
    )
}

/**
 * A soft shade over the top of a page, so rows scrolling under the folded header fade out instead of being cut off
 * along a line. It has no edge: it starts dark at the top and eases to nothing.
 */
@Composable
internal fun MusicHeaderFade(modifier: Modifier = Modifier, height: androidx.compose.ui.unit.Dp = 120.dp, strength: Float = 0.78f) {
    Spacer(
        modifier
            .fillMaxWidth()
            .height(height)
            .background(
                Brush.verticalGradient(
                    0f to Color.Black.copy(alpha = strength),
                    0.35f to Color.Black.copy(alpha = strength * 0.72f),
                    0.65f to Color.Black.copy(alpha = strength * 0.28f),
                    0.85f to Color.Black.copy(alpha = strength * 0.07f),
                    1f to Color.Transparent
                )
            )
    )
}

/**
 * The Nuvio profile in use, as the avatar on the account button at the top right. The page the button opens still
 * manages the YouTube Music account; the avatar is the listener's own profile.
 */
@Composable
internal fun MusicProfileAvatar(modifier: Modifier = Modifier, fallbackTint: Color = MusicPalette.textSecondary) {
    val profile = com.nuvio.app.features.profiles.ProfileRepository.state.collectAsState().value.activeProfile
    if (profile != null) {
        com.nuvio.app.AppLoadingProfileAvatar(profile = profile, modifier = modifier)
    } else {
        Box(modifier, contentAlignment = Alignment.Center) {
            Icon(
                Icons.Default.AccountCircle,
                contentDescription = null,
                tint = fallbackTint,
                modifier = Modifier.size(26.dp)
            )
        }
    }
}

/** True on a phone, held either way: the short side of its screen is under 600 dp. A tablet is wide both ways. */
@Composable
internal fun isPhoneScreen(): Boolean =
    androidx.compose.ui.platform.LocalConfiguration.current.smallestScreenWidthDp < 600
