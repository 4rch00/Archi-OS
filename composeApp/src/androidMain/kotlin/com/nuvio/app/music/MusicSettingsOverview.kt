package com.nuvio.app.music

import android.os.Build
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Vibration
import androidx.compose.material.icons.filled.Animation
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Equalizer
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.SignalCellularAlt
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.Timelapse
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.Icon
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/** The pages the Music settings are split into. Each opens from the overview. */
internal enum class SettingsGroup(val titleRes: StringResource, val icon: ImageVector) {
    PLAYBACK(Res.string.music_set_group_playback, Icons.Default.PlayArrow),
    TRANSITIONS(Res.string.music_set_group_transitions, Icons.Default.SwapHoriz),
    EQUALIZER(Res.string.music_set_group_equalizer, Icons.Default.Equalizer),
    LYRICS(Res.string.music_set_group_lyrics, Icons.Default.MusicNote),
    SOURCES(Res.string.music_set_group_sources, Icons.Default.Extension),
    DOWNLOADS(Res.string.music_set_group_downloads, Icons.Default.Download),
    DATA_SAVER(Res.string.music_setp_group_data_saver, Icons.Default.SignalCellularAlt),
    HOME(Res.string.music_set_group_home, Icons.Default.Home),
    SYNC(Res.string.music_sync_group, Icons.Default.Sync),
    TIMER(Res.string.music_set_group_timer, Icons.Default.Schedule),
    BLOCKED(Res.string.music_blocked_title, Icons.Default.Block),
    MODULES(Res.string.music_modules_title, Icons.Default.Extension),
    /** Shown at the very top of Music settings, as a feature of its own; opens the Modules page on the store. */
    MODULE_STORE(Res.string.music_mstore_entry_title, Icons.Default.Extension),
    /** The Customization page: accent, corners, cover rounding, font, motion and the player look. */
    LOOK(Res.string.music_settings_dash_customization_title, Icons.Default.Palette),
}

/**
 * The top of Music settings, as a dashboard: the Module store first, then quick switches for three real settings,
 * then wide cards and a two-column grid with one tile per page. The look and motion cards and the link rows sit
 * below the grid. While searching, only the matching items show, as one plain list.
 */
@Composable
internal fun SettingsOverview(
    onOpen: (SettingsGroup) -> Unit,
    firstFocus: FocusRequester,
    onOpenParty: () -> Unit = {},
    onOpenIntegrations: () -> Unit = {},
    onOpenStorage: () -> Unit = {},
    onOpenProfile: () -> Unit = {},
    /** True when the overview sits in a narrow pane beside the opened page, so it keeps its single-column look. */
    narrow: Boolean = false,
) {
    val speed by MusicMotion.speed.collectAsState()
    val blurLevel by MusicMotion.blurLevel.collectAsState()
    val follow by MusicMotion.followSystem.collectAsState()
    val crossfade by MusicSettings.crossfadeSeconds.collectAsState()
    val transitionMode by MusicSettings.transitionMode.collectAsState()
    val eq by MusicSettings.equalizerPreset.collectAsState()
    val eqEnabled by MusicSettings.equalizerEnabled.collectAsState()
    val quality by MusicSettings.downloadQuality.collectAsState()
    val audioQuality by MusicSettings.chosenAudioQuality.collectAsState()
    val dataSaver by MusicSettings.dataSaverEnabled.collectAsState()
    val crossmix by MusicSettings.crossmixEnabled.collectAsState()
    val hideKids by MusicSettings.hideKidsMusic.collectAsState()
    val playlistsFeedLiked by MusicSettings.playlistsFeedLiked.collectAsState()
    val hapticsOn by MusicSettings.hapticsEnabled.collectAsState()
    val animatedArtOn by MusicSettings.animatedArt.collectAsState()
    val tiltSetting by MusicSettings.tiltEffect.collectAsState()
    val tiltOn = tiltSetting ?: MusicTilt.capableByDefault(androidx.compose.ui.platform.LocalContext.current)
    val playback by MusicPlayer.state.collectAsState()

    var query by rememberSaveable { mutableStateOf("") }
    val q = query.trim()
    val searching = q.isNotEmpty()
    fun hit(vararg texts: String) = !searching || texts.any { it.contains(q, ignoreCase = true) }

    val animTitle = stringResource(Res.string.music_set_anim_title)
    val animDetail = stringResource(Res.string.music_set_anim_detail)
    val blurTitle = stringResource(Res.string.music_set_blur_title)
    val blurDetail = stringResource(Res.string.music_set_blur_detail)
    val followTitle = stringResource(Res.string.music_set_follow_title)
    val followDetail = stringResource(Res.string.music_set_follow_detail)
    val partyTitle = stringResource(Res.string.music_tab_party)
    val partySub = stringResource(Res.string.music_set_sub_party)
    val integTitle = stringResource(Res.string.compose_settings_page_integrations)
    val integSub = stringResource(Res.string.music_set_sub_integrations)
    val crossmixTitle = stringResource(Res.string.music_settings_crossmix)
    val dataSaverTitle = stringResource(Res.string.music_setp_group_data_saver)
    val kidsTitle = stringResource(Res.string.music_settings_hide_kids)
    val kidsDetail = stringResource(Res.string.music_settings_hide_kids_detail)
    val storeDetail = stringResource(Res.string.music_settings_dash_store_detail)
    val browseLabel = stringResource(Res.string.music_settings_dash_browse)
    val customTitle = stringResource(Res.string.music_settings_dash_customization_title)
    val customSummary = stringResource(Res.string.music_settings_dash_customization_summary)
    val lyricsTitle = stringResource(Res.string.music_settings_dash_lyrics_title)

    val remaining = playback.sleepTimerRemainingMs
    val modulesSummary = rememberMusicModulesSummary()
    val summaries = mapOf(
        SettingsGroup.PLAYBACK to "${stringResource(Res.string.music_set_sub_playback)} · ${stringResource(audioQuality.labelRes)}",
        SettingsGroup.TRANSITIONS to when (transitionMode) {
            MusicTransitionMode.CROSSMIX -> stringResource(Res.string.music_set_sub_crossmix)
            MusicTransitionMode.FADE -> stringResource(Res.string.music_set_sub_crossfade, crossfade)
            MusicTransitionMode.GAPLESS -> stringResource(Res.string.music_set_sub_gapless)
            MusicTransitionMode.OFF -> stringResource(Res.string.compose_action_off)
        },
        SettingsGroup.EQUALIZER to if (eqEnabled) {
            stringResource(eq.labelRes)
        } else {
            stringResource(Res.string.compose_action_off)
        },
        SettingsGroup.LYRICS to stringResource(Res.string.music_set_sub_lyrics),
        SettingsGroup.SOURCES to stringResource(Res.string.music_set_sub_sources),
        SettingsGroup.DOWNLOADS to stringResource(Res.string.music_set_sub_downloads, stringResource(quality.labelRes)),
        SettingsGroup.DATA_SAVER to stringResource(
            if (dataSaver) Res.string.music_setp_sub_data_saver_on else Res.string.music_setp_sub_data_saver_off
        ),
        SettingsGroup.HOME to stringResource(Res.string.music_set_sub_home),
        SettingsGroup.TIMER to if (playback.sleepTimerMinutes != null && remaining != null) {
            stringResource(Res.string.music_settings_sleep_timer_remaining, formatMusicTime(remaining))
        } else {
            stringResource(Res.string.compose_action_off)
        },
        SettingsGroup.SYNC to musicSyncSummary(),
        SettingsGroup.BLOCKED to stringResource(Res.string.music_blocked_sub),
        SettingsGroup.MODULES to modulesSummary,
        SettingsGroup.MODULE_STORE to stringResource(Res.string.music_mstore_entry_detail),
        SettingsGroup.LOOK to customSummary,
    )
    val customKeywords = "${keywordsMotion()} ${stringResource(Res.string.music_custom_kw)}"
    val keywords = mapOf(
        SettingsGroup.PLAYBACK to
            "${stringResource(Res.string.music_set_kw_playback)} ${stringResource(Res.string.music_setp_kw_playback)}",
        SettingsGroup.TRANSITIONS to
            "${stringResource(Res.string.music_set_kw_transitions)} ${stringResource(Res.string.music_trans_kw)}",
        SettingsGroup.EQUALIZER to
            "${stringResource(Res.string.music_set_kw_equalizer)} ${stringResource(Res.string.music_eq_kw)}",
        SettingsGroup.LYRICS to
            "${stringResource(Res.string.music_set_kw_lyrics)} ${stringResource(Res.string.music_setp_kw_lyrics)}",
        SettingsGroup.SOURCES to
            "${stringResource(Res.string.music_set_kw_sources)} ${stringResource(Res.string.music_setp_kw_sources)}",
        SettingsGroup.DOWNLOADS to
            "${stringResource(Res.string.music_set_kw_downloads)} ${stringResource(Res.string.music_setp_kw_downloads)}",
        SettingsGroup.DATA_SAVER to stringResource(Res.string.music_setp_kw_data_saver),
        SettingsGroup.HOME to
            "${stringResource(Res.string.music_set_kw_home)} ${stringResource(Res.string.music_setp_kw_home)}",
        SettingsGroup.TIMER to
            "${stringResource(Res.string.music_set_kw_timer)} ${stringResource(Res.string.music_setp_kw_timer)}",
        SettingsGroup.SYNC to stringResource(Res.string.music_sync_kw),
        SettingsGroup.BLOCKED to
            "${stringResource(Res.string.music_set_kw_blocked)} ${stringResource(Res.string.music_setp_kw_blocked)}",
        SettingsGroup.MODULES to stringResource(Res.string.music_modules_kw),
        SettingsGroup.MODULE_STORE to stringResource(Res.string.music_modules_kw),
        SettingsGroup.LOOK to customKeywords,
    )
    val groupTitles = SettingsGroup.entries.associateWith { stringResource(it.titleRes) }
    val showAnim = hit(animTitle, animDetail, keywordsMotion())
    val showBlur = Build.VERSION.SDK_INT >= 31 && hit(blurTitle, blurDetail)
    val showFollow = hit(followTitle, followDetail)
    val showParty = hit(partyTitle, partySub, stringResource(Res.string.music_set_kw_party))
    val showInteg = hit(integTitle, integSub, stringResource(Res.string.music_set_kw_integrations))
    val showCustom = hit(customTitle, customSummary, customKeywords)
    fun showGroup(g: SettingsGroup) = hit(groupTitles.getValue(g), summaries.getValue(g), keywords[g].orEmpty())
    val anyHit = showAnim || showBlur || showFollow || showParty || showInteg || showCustom ||
        SettingsGroup.entries.any(::showGroup)

    val openLook: () -> Unit = { onOpen(SettingsGroup.LOOK) }
    // Landscape (700 dp or more): the profile and customization cards sit side by side and the grid has three columns.
    val landscape = !narrow && LocalConfiguration.current.screenWidthDp >= 700
    val gridColumns = if (landscape) 3 else 2

    @Composable
    fun dashCard(g: SettingsGroup, title: String, modifier: Modifier = Modifier, wide: Boolean = false) {
        DashboardCard(g.icon, title, summaries.getValue(g), { onOpen(g) }, modifier, wide)
    }

    // The pages that sit in the wide cards or in the grid, in the order they show.
    val tileGroups = listOf(
        SettingsGroup.TRANSITIONS,
        SettingsGroup.EQUALIZER,
        SettingsGroup.SOURCES,
        SettingsGroup.DOWNLOADS,
        SettingsGroup.DATA_SAVER,
        SettingsGroup.HOME,
        SettingsGroup.SYNC,
        SettingsGroup.TIMER,
        SettingsGroup.BLOCKED,
    )

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        SettingsSearchBox(query = query, onChange = { query = it })
        if (searching && !anyHit) {
            Text(
                text = stringResource(Res.string.music_set_search_none, q),
                color = MusicPalette.textSecondary,
                fontSize = 14.sp,
                modifier = Modifier.padding(start = 4.dp, top = 8.dp)
            )
        }

        if (searching) {
            // Search: one plain list of whatever matches, in the same order as the dashboard.
            SettingsCard {
                if (showCustom) LinkRow(Icons.Default.Palette, customTitle, customSummary, openLook, flat = true)
                if (showGroup(SettingsGroup.PLAYBACK)) {
                    GroupRow(SettingsGroup.PLAYBACK, summaries.getValue(SettingsGroup.PLAYBACK), onOpen, Modifier.focusRequester(firstFocus))
                }
                if (showGroup(SettingsGroup.LYRICS)) GroupRow(SettingsGroup.LYRICS, summaries.getValue(SettingsGroup.LYRICS), onOpen)
                tileGroups.forEach { g ->
                    if (showGroup(g)) GroupRow(g, summaries.getValue(g), onOpen)
                }
            }
        } else {
            val quickSwitches: @Composable () -> Unit = {
                QuickSwitchRow {
                    QuickSwitchPill(
                        label = crossmixTitle,
                        icon = Icons.Default.SwapHoriz,
                        checked = crossmix,
                        onChange = { MusicPlayer.setCrossmixEnabled(it) },
                    )
                    QuickSwitchPill(
                        label = dataSaverTitle,
                        icon = Icons.Default.SignalCellularAlt,
                        checked = dataSaver,
                        onChange = MusicSettings::setDataSaverEnabled,
                    )
                    QuickSwitchPill(
                        label = kidsTitle,
                        icon = Icons.Default.Block,
                        checked = hideKids,
                        onChange = MusicSettings::setHideKidsMusic,
                    )
                }
            }

            if (landscape) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .height(IntrinsicSize.Min),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    ListeningProfileCard(
                        onOpen = onOpenProfile,
                        modifier = Modifier.weight(1f).fillMaxHeight(),
                    )
                    DashboardCard(
                        icon = Icons.Default.Palette,
                        title = customTitle,
                        summary = customSummary,
                        onOpen = openLook,
                        modifier = Modifier.weight(1f).fillMaxHeight(),
                        wide = true,
                    )
                }
                quickSwitches()
            } else {
                ListeningProfileCard(onOpen = onOpenProfile)
                quickSwitches()
                DashboardCard(
                    icon = Icons.Default.Palette,
                    title = customTitle,
                    summary = customSummary,
                    onOpen = openLook,
                    wide = true,
                )
            }
            dashCard(SettingsGroup.PLAYBACK, groupTitles.getValue(SettingsGroup.PLAYBACK), Modifier.focusRequester(firstFocus), wide = true)
            dashCard(SettingsGroup.LYRICS, lyricsTitle, wide = true)

            tileGroups.chunked(gridColumns).forEach { row ->
                Row(
                    Modifier
                        .fillMaxWidth()
                        .height(IntrinsicSize.Min),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    row.forEach { g -> dashCard(g, groupTitles.getValue(g), Modifier.weight(1f)) }
                    repeat(gridColumns - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }

        // A look module that is on says so here; the look and motion controls themselves are on the Customization
        // page, and show here only as search results.
        if (!searching) MusicLookSummaryCard()
        if (searching && showAnim) AnimationCard(speed = speed, onSelect = MusicMotion::setSpeed)
        // Soft focus needs Android 12's blur effect, so older phones don't get a control that does nothing.
        if (searching && showBlur) BlurCard(level = blurLevel, onSelect = MusicMotion::setBlurLevel)
        if (searching && showFollow) {
            SettingsCard {
                ToggleRow(
                    icon = Icons.Default.Timelapse,
                    title = followTitle,
                    detail = followDetail,
                    checked = follow,
                    onChange = MusicMotion::setFollowSystem,
                    flat = true
                )
            }
        }

        if (!searching) Head(stringResource(Res.string.music_set_head_tools))
        SettingsCard {
            if (showParty) LinkRow(Icons.Default.Groups, partyTitle, partySub, onOpenParty, flat = true)
            if (showInteg) LinkRow(Icons.Default.Link, integTitle, integSub, onOpenIntegrations, flat = true)
            ToggleRow(
                icon = Icons.Default.Animation,
                title = stringResource(Res.string.music_settings_animated_art),
                detail = stringResource(Res.string.music_settings_animated_art_detail),
                checked = animatedArtOn,
                onChange = MusicSettings::setAnimatedArt,
                flat = true
            )
            ToggleRow(
                icon = Icons.Default.Animation,
                title = stringResource(Res.string.music_settings_tilt_art),
                detail = stringResource(Res.string.music_settings_tilt_art_detail),
                checked = tiltOn,
                onChange = MusicSettings::setTiltEffect,
                flat = true
            )
            ToggleRow(
                icon = Icons.Default.Vibration,
                title = stringResource(Res.string.music_settings_haptics),
                detail = stringResource(Res.string.music_settings_haptics_detail),
                checked = hapticsOn,
                onChange = MusicSettings::setHapticsEnabled,
                flat = true
            )
            ToggleRow(
                icon = Icons.Default.Favorite,
                title = stringResource(Res.string.music_settings_playlists_feed_liked),
                detail = stringResource(Res.string.music_settings_playlists_feed_liked_detail),
                checked = playlistsFeedLiked,
                onChange = MusicSettings::setPlaylistsFeedLiked,
                flat = true
            )
            if (searching) LinkRow(Icons.Default.Person, stringResource(Res.string.music_entry_profile), stringResource(Res.string.music_entry_profile_sub), onOpenProfile, flat = true)
            LinkRow(Icons.Default.Storage, stringResource(Res.string.music_entry_storage), stringResource(Res.string.music_entry_storage_sub), onOpenStorage, flat = true)
        }
    }
}

/**
 * A rounded group of rows. The rows sit flush inside it and the one-pixel gaps between them show
 * the divider colour, so the group reads as one list and no row needs its own edge.
 */
@Composable
internal fun SettingsCard(content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(musicCorner(26.dp)))
            .background(MusicPalette.border),
        verticalArrangement = Arrangement.spacedBy(1.dp),
        content = content
    )
}

@Composable
private fun keywordsMotion(): String = stringResource(Res.string.music_set_kw_motion)

@Composable
private fun SettingsSearchBox(query: String, onChange: (String) -> Unit) {
    val hint = stringResource(Res.string.music_set_search_hint)
    val clear = stringResource(Res.string.music_set_search_clear)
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

@Composable
internal fun Head(text: String) {
    Text(
        text = text.uppercase(),
        color = MusicPalette.textMuted,
        fontSize = 13.sp,
        letterSpacing = 0.9.sp,
        fontWeight = FontWeight.Bold,
        modifier = Modifier.padding(start = 4.dp, top = 14.dp, bottom = 2.dp)
    )
}

@Composable
private fun AnimationCard(speed: MotionSpeed, onSelect: (MotionSpeed) -> Unit) {
    val offLabel = stringResource(Res.string.compose_action_off)
    val labels = mapOf(
        MotionSpeed.OFF to offLabel,
        MotionSpeed.HALF to stringResource(Res.string.music_set_anim_half),
        MotionSpeed.NORMAL to stringResource(Res.string.music_set_anim_normal),
        MotionSpeed.DOUBLE to stringResource(Res.string.music_set_anim_double),
    )
    val previewLabel = stringResource(Res.string.music_set_anim_preview)
    var flip by remember { mutableStateOf(false) }
    LaunchedEffect(speed) { flip = !flip }
    val position by animateFloatAsState(
        targetValue = if (flip) 1f else 0f,
        animationSpec = motionSpring(dampingRatio = 0.75f, stiffness = 120f),
        label = "speedPreview"
    )
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(musicCorner(28.dp)))
            .background(MusicPalette.surface)
            .padding(18.dp)
    ) {
        Text(
            text = stringResource(Res.string.music_set_anim_title),
            color = MusicPalette.text,
            fontSize = 16.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = (-0.3).sp
        )
        Text(
            text = stringResource(Res.string.music_set_anim_detail),
            color = MusicPalette.textSecondary,
            fontSize = 13.sp
        )
        Spacer(Modifier.height(14.dp))
        Box(
            Modifier
                .fillMaxWidth()
                .height(36.dp)
                .clip(RoundedCornerShape(musicCorner(18.dp)))
                .background(MusicPalette.surfaceRaised)
                .semantics { contentDescription = previewLabel }
        ) {
            Box(
                Modifier
                    .align(BiasAlignment(horizontalBias = position * 2f - 1f, verticalBias = 0f))
                    .padding(4.dp)
                    .size(28.dp)
                    .clip(CircleShape)
                    .background(MusicPalette.accent)
            )
        }
        Spacer(Modifier.height(12.dp))
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            MotionSpeed.entries.forEach { option ->
                val on = option == speed
                val bg by animateColorAsState(
                    if (on) Color.White else MusicPalette.surfaceRaised,
                    animationSpec = motionTween(200),
                    label = "speedOption"
                )
                var focused by remember { mutableStateOf(false) }
                Box(
                    Modifier
                        .weight(1f)
                        .heightIn(min = 44.dp)
                        .clip(RoundedCornerShape(musicCorner(22.dp)))
                        .background(bg)
                        .border(
                            2.dp,
                            if (focused) MusicPalette.accent else Color.Transparent,
                            RoundedCornerShape(musicCorner(22.dp))
                        )
                        .semantics {
                            selected = on
                            role = Role.RadioButton
                        }
                        .onFocusChanged { focused = it.isFocused }
                        .clickable { onSelect(option) },
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = labels.getValue(option),
                        color = if (on) Color.Black else MusicPalette.text,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }
    }
}

@Composable
internal fun IconTile(icon: ImageVector) {
    Box(
        Modifier
            .size(36.dp)
            .clip(RoundedCornerShape(musicCorner(12.dp)))
            .background(MusicPalette.surfaceFocused),
        contentAlignment = Alignment.Center
    ) {
        Icon(icon, contentDescription = null, tint = MusicPalette.text, modifier = Modifier.size(20.dp))
    }
}

@Composable
private fun GroupRow(
    group: SettingsGroup,
    summary: String,
    onOpen: (SettingsGroup) -> Unit,
    modifier: Modifier = Modifier,
) {
    // Group rows only appear inside a SettingsCard, so they sit flat there.
    LinkRow(group.icon, stringResource(group.titleRes), summary, { onOpen(group) }, modifier, flat = true)
}

@Composable
internal fun LinkRow(
    icon: ImageVector,
    title: String,
    summary: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    flat: Boolean = false,
) {
    var focused by remember { mutableStateOf(false) }
    val shape = if (flat) RectangleShape else RoundedCornerShape(musicCorner(18.dp))
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = 66.dp)
            .clip(shape)
            .background(MusicPalette.surface)
            .border(2.dp, if (focused) MusicPalette.accent else Color.Transparent, shape)
            .semantics { role = Role.Button }
            .onFocusChanged { focused = it.isFocused }
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        IconTile(icon)
        Column(Modifier.weight(1f)) {
            Text(
                text = title,
                color = MusicPalette.text,
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = (-0.3).sp
            )
            Text(
                text = summary,
                color = MusicPalette.textSecondary,
                fontSize = 13.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
        Icon(
            Icons.AutoMirrored.Filled.KeyboardArrowRight,
            contentDescription = null,
            tint = MusicPalette.textMuted,
            modifier = Modifier.size(22.dp)
        )
    }
}

@Composable
internal fun ToggleRow(
    icon: ImageVector,
    title: String,
    detail: String,
    checked: Boolean,
    onChange: (Boolean) -> Unit,
    flat: Boolean = false,
) {
    var focused by remember { mutableStateOf(false) }
    val shape = if (flat) RectangleShape else RoundedCornerShape(musicCorner(18.dp))
    val trackColor by animateColorAsState(
        targetValue = if (checked) MusicPalette.accent else MusicPalette.surfaceFocused,
        animationSpec = motionTween(200),
        label = "toggleTrack"
    )
    val knob by animateFloatAsState(
        targetValue = if (checked) 1f else 0f,
        animationSpec = motionSpring(dampingRatio = 0.8f, stiffness = 500f),
        label = "toggleKnob"
    )
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 66.dp)
            .clip(shape)
            .background(MusicPalette.surface)
            .border(2.dp, if (focused) MusicPalette.accent else Color.Transparent, shape)
            .onFocusChanged { focused = it.isFocused }
            .toggleable(value = checked, role = Role.Switch, onValueChange = onChange)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        IconTile(icon)
        Column(Modifier.weight(1f)) {
            Text(
                text = title,
                color = MusicPalette.text,
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = (-0.3).sp
            )
            Text(text = detail, color = MusicPalette.textSecondary, fontSize = 13.sp)
        }
        Box(
            Modifier
                .width(50.dp)
                .height(30.dp)
                .clip(CircleShape)
                .background(trackColor)
                .padding(3.dp)
        ) {
            Box(
                Modifier
                    .align(BiasAlignment(horizontalBias = knob * 2f - 1f, verticalBias = 0f))
                    .size(24.dp)
                    .clip(CircleShape)
                    .background(Color.White)
            )
        }
    }
}
