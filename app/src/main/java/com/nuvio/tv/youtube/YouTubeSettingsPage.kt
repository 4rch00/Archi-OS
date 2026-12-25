package com.nuvio.tv.youtube

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Dashboard
import androidx.compose.material.icons.filled.Forum
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Tab
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.nuvio.tv.music.mpx
import com.nuvio.tv.music.msp
import kotlinx.coroutines.delay
import java.util.Locale

/*
 * The mockup's Settings page, inside OneTube: categories down the left, and the chosen category's
 * rows on the right. OK on a switch flips it; OK on a value steps to its next choice; Left goes back
 * to the categories. Every row reads and writes the same stored settings Nuvio's own Settings screen
 * uses for OneTube, so the two never disagree.
 */

private enum class RowKind { TOGGLE, CHOICE, ACTION }

private class SetRow(
    val title: String,
    val sub: String,
    val kind: RowKind,
    val on: Boolean = false,
    val value: String = "",
    val run: () -> Unit
)

private class SetCategory(val name: String, val icon: ImageVector, val sub: String)

private val Categories = listOf(
    SetCategory("Appearance", Icons.Default.Palette, "Color theme and AMOLED come from Nuvio Appearance and apply here. These are only for OneTube."),
    SetCategory("Home rows", Icons.Default.Home, "Choose which rows Home shows."),
    SetCategory("Tabs", Icons.Default.Tab, "The strip at the top. Turning one off hides it everywhere."),
    SetCategory("Feeds", Icons.Default.Tune, "What appears in the rows and grids."),
    SetCategory("Playback", Icons.Default.PlayArrow, "How videos start and play."),
    SetCategory("SponsorBlock", Icons.Default.Shield, "Skips the parts people have marked as sponsors, intros and reminders."),
    SetCategory("Player controls", Icons.Default.Dashboard, "Choose which buttons the player shows."),
    SetCategory("Live chat", Icons.Default.Forum, "The chat shown over live videos. OK steps to the next choice."),
    SetCategory("Account", Icons.Default.Person, "Who is signed in to OneTube.")
)

/** A short list of regions to step through; the full list stays in Nuvio's own Settings. */
private val RegionCycle = listOf("", "US", "GB", "CA", "AU", "NZ", "IE", "IN", "DE", "FR", "ES", "IT", "BR", "MX", "JP", "KR", "PH")

private fun regionName(code: String): String =
    if (code.isBlank()) "Automatic"
    else runCatching { Locale.Builder().setRegion(code).build().getDisplayCountry(Locale.getDefault()) }
        .getOrNull()?.takeIf { it.isNotBlank() } ?: code

@Composable
internal fun OtSettingsPage(
    onAccounts: () -> Unit,
    onNuvioSettings: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    var category by remember { mutableIntStateOf(0) }
    // Bumped after every change so the rows read their stored value again.
    var tick by remember { mutableIntStateOf(0) }
    val bump: () -> Unit = { tick++ }
    val railFocus = remember { List(Categories.size) { FocusRequester() } }
    val firstRowFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        delay(80)
        runCatching { railFocus[0].requestFocus() }
    }

    val rows = settingsRows(category, tick, context, bump, onAccounts, onNuvioSettings)

    Row(
        modifier.fillMaxSize().padding(top = 8.mpx),
        horizontalArrangement = Arrangement.spacedBy(44.mpx)
    ) {
        Column(Modifier.width(420.mpx).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(6.mpx)) {
            Categories.forEachIndexed { index, cat ->
                OtCategoryItem(
                    cat = cat,
                    selected = index == category,
                    modifier = Modifier
                        .focusRequester(railFocus[index])
                        .focusProperties { if (rows.isNotEmpty()) right = firstRowFocus },
                    onFocused = { category = index }
                ) {
                    runCatching { firstRowFocus.requestFocus() }
                }
            }
        }
        Column(Modifier.weight(1f).fillMaxHeight()) {
            Text(Categories[category].name, color = OtInk, fontSize = 46.msp, fontWeight = FontWeight.ExtraBold)
            Text(
                Categories[category].sub,
                color = OtInk3,
                fontSize = 23.msp,
                modifier = Modifier.padding(top = 6.mpx, bottom = 22.mpx)
            )
            LazyColumn(
                verticalArrangement = Arrangement.spacedBy(6.mpx),
                modifier = Modifier.fillMaxWidth().weight(1f)
            ) {
                itemsIndexed(rows) { index, row ->
                    OtSettingsRow(
                        row = row,
                        modifier = Modifier
                            .then(if (index == 0) Modifier.focusRequester(firstRowFocus) else Modifier)
                            // Left always returns to the category you came from, not whichever sits beside the row.
                            .focusProperties { left = railFocus[category] }
                    )
                }
            }
        }
    }
}

@Composable
private fun OtCategoryItem(
    cat: SetCategory,
    selected: Boolean,
    modifier: Modifier,
    onFocused: () -> Unit,
    onClick: () -> Unit
) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(20.mpx)
    Row(
        modifier
            .fillMaxWidth()
            .height(78.mpx)
            .clip(shape)
            .background(if (focused) OtFocusFill else if (selected) OtCur else Color.Transparent)
            .onFocusChanged {
                focused = it.isFocused
                if (it.isFocused) onFocused()
            }
            .clickable(onClick = onClick)
            .padding(horizontal = 24.mpx),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(18.mpx)
    ) {
        Icon(cat.icon, contentDescription = null, tint = if (focused) OtFocusInk else OtInk2, modifier = Modifier.size(32.mpx))
        Text(
            cat.name,
            color = if (focused) OtFocusInk else OtInk,
            fontSize = 27.msp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1
        )
    }
}

@Composable
private fun OtSettingsRow(row: SetRow, modifier: Modifier) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(22.mpx)
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = 84.mpx)
            .clip(shape)
            .background(if (focused) OtFocusFill else OtSoft)
            .onFocusChanged { focused = it.isFocused }
            .clickable(onClick = row.run)
            .padding(horizontal = 26.mpx, vertical = 12.mpx),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(20.mpx)
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                row.title,
                color = if (focused) OtFocusInk else OtInk,
                fontSize = 27.msp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (row.sub.isNotBlank()) {
                Text(
                    row.sub,
                    color = if (focused) OtFocusInk.copy(alpha = 0.72f) else OtInk3,
                    fontSize = 21.msp,
                    modifier = Modifier.padding(top = 2.mpx),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        when (row.kind) {
            RowKind.TOGGLE -> OtSwitch(row.on, focused)
            RowKind.CHOICE -> {
                Text(
                    row.value,
                    color = if (focused) OtFocusInk else OtInk2,
                    fontSize = 25.msp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1
                )
                Icon(
                    Icons.AutoMirrored.Filled.KeyboardArrowRight,
                    contentDescription = null,
                    tint = if (focused) OtFocusInk else OtInk3,
                    modifier = Modifier.size(30.mpx)
                )
            }
            RowKind.ACTION -> {
                if (row.value.isNotBlank()) {
                    Text(row.value, color = if (focused) OtFocusInk else OtInk2, fontSize = 24.msp, maxLines = 1)
                }
                Icon(
                    Icons.AutoMirrored.Filled.KeyboardArrowRight,
                    contentDescription = null,
                    tint = if (focused) OtFocusInk else OtInk3,
                    modifier = Modifier.size(30.mpx)
                )
            }
        }
    }
}

@Composable
private fun OtSwitch(on: Boolean, focused: Boolean) {
    val track = if (on) {
        if (focused) OtFocusInk else OtInk
    } else {
        if (focused) Color(0x470D0D0D) else Color(0x33FFFFFF)
    }
    val knob = if (on) {
        if (focused) OtFocusFill else OtBg
    } else {
        Color.White
    }
    Box(
        Modifier.width(84.mpx).height(46.mpx).clip(CircleShape).background(track),
        contentAlignment = if (on) Alignment.CenterEnd else Alignment.CenterStart
    ) {
        Box(Modifier.padding(horizontal = 5.mpx).size(36.mpx).clip(CircleShape).background(knob))
    }
}

private fun <T> next(list: List<T>, current: T): T =
    list[(list.indexOf(current).coerceAtLeast(0) + 1) % list.size]

/** The rows for one category, read from the stored settings each time [bump] has run. */
@Composable
@Suppress("UNUSED_PARAMETER")
private fun settingsRows(
    category: Int,
    tick: Int,
    context: android.content.Context,
    bump: () -> Unit,
    onAccounts: () -> Unit,
    onNuvioSettings: () -> Unit
): List<SetRow> {
    fun toggle(title: String, sub: String, on: Boolean, set: (Boolean) -> Unit) =
        SetRow(title, sub, RowKind.TOGGLE, on = on, run = { set(!on); bump() })
    fun choice(title: String, sub: String, value: String, step: () -> Unit) =
        SetRow(title, sub, RowKind.CHOICE, value = value, run = { step(); bump() })

    return when (category) {
        0 -> {
            val columns = YouTubeSettings.posterColumns(context)
            listOf(
                toggle("Stage header on Home", "The large title and preview that follow your focus. Off gives plain rows.", YouTubeSettings.homeStage(context)) {
                    YouTubeSettings.setHomeStage(context, it)
                },
                toggle("Video previews", "The picture plays while a video is in focus.", YouTubeSettings.videoPreviews(context)) {
                    YouTubeSettings.setVideoPreviews(context, it)
                },
                choice("Videos per row", "In grids. Rows keep their own size.", "$columns") {
                    YouTubeSettings.setPosterColumns(context, if (columns >= 5) 3 else columns + 1)
                },
                toggle("Show clock", "In the top bar.", YouTubeSettings.showClock(context)) {
                    YouTubeSettings.setShowClock(context, it)
                },
                toggle("Continue watching on Nuvio Home", "Also show OneTube videos you started in their own row on Nuvio Home.", YouTubeSettings.continueWatchingOnHome(context)) {
                    YouTubeSettings.setContinueWatchingOnHome(context, it)
                }
            )
        }
        1 -> {
            val hidden = YouTubeSettings.hiddenHomeRows(context)
            YouTubeSettings.HOME_ROW_CHOICES.map { (key, label) ->
                toggle(label, "", key !in hidden) { YouTubeSettings.setHomeRowShown(context, key, it) }
            }
        }
        2 -> {
            val hiddenTabs = YouTubeSettings.hiddenTabs(context)
            val order = YouTubeSettings.tabOrder(context)
            val shownCount = order.count { it.name !in hiddenTabs }
            listOf(
                toggle("Open on the last tab", "Off: the page always opens on the first tab.", YouTubeSettings.rememberLastTab(context)) {
                    YouTubeSettings.setRememberLastTab(context, it)
                },
                toggle("Refresh a tab when you return to it", "If it has gone stale, after an hour.", YouTubeSettings.autoRefreshTabs(context)) {
                    YouTubeSettings.setAutoRefreshTabs(context, it)
                },
                toggle("Switch tabs as you move", "Moving the remote onto a tab selects it without pressing OK.", YouTubeSettings.switchTabsOnFocus(context)) {
                    YouTubeSettings.setSwitchTabsOnFocus(context, it)
                }
            ) + order.map { tab ->
                val shown = tab.name !in hiddenTabs
                SetRow(
                    context.getString(tab.titleRes),
                    if (tab.needsSignIn) "Needs sign-in" else "",
                    RowKind.TOGGLE,
                    on = shown,
                    run = {
                        // At least one tab always stays.
                        if (!shown || shownCount > 1) YouTubeSettings.setTabVisible(context, tab, !shown)
                        bump()
                    }
                )
            }
        }
        3 -> {
            val region = YouTubeSettings.contentRegion(context)
            val blocked = YouTubeSettings.hiddenChannels(context)
            val words = YouTubeSettings.hiddenKeywords(context)
            listOf(
                toggle("Hide Shorts", "Removes the tab, the Home row and Shorts in channels.", YouTubeSettings.hideShorts(context)) {
                    YouTubeSettings.setHideShorts(context, it)
                },
                toggle("Hide watched videos", "Anything you have seen most of.", YouTubeSettings.hideWatched(context)) {
                    YouTubeSettings.setHideWatched(context, it)
                },
                toggle("Hide upcoming premieres", "Premieres and streams that have not started yet.", YouTubeSettings.hideUpcoming(context)) {
                    YouTubeSettings.setHideUpcoming(context, it)
                },
                toggle("DeArrow titles", "Replaces clickbait titles with plain descriptions.", YouTubeSettings.deArrowTitles(context)) {
                    YouTubeSettings.setDeArrowTitles(context, it)
                },
                toggle("DeArrow thumbnails", "Pictures picked from the video itself.", YouTubeSettings.deArrowThumbnails(context)) {
                    YouTubeSettings.setDeArrowThumbnails(context, it)
                },
                choice("Content region", "Sets what is trending in News and Live. More regions are in Nuvio Settings.", regionName(region)) {
                    val cycle = if (region in RegionCycle) RegionCycle else RegionCycle + region
                    val to = next(cycle, region)
                    YouTubeSettings.setContentRegion(context, to)
                    YouTubeContentRegion.apply(context)
                },
                SetRow(
                    "Hidden channels",
                    if (blocked.isEmpty()) "None hidden." else "OK brings them all back.",
                    RowKind.ACTION,
                    value = "${blocked.size}",
                    run = {
                        blocked.forEach { YouTubeSettings.unhideChannel(context, it.first) }
                        bump()
                    }
                ),
                SetRow(
                    "Hidden words",
                    if (words.isEmpty()) "None. Add words in Nuvio Settings." else "OK stops hiding all of them.",
                    RowKind.ACTION,
                    value = "${words.size}",
                    run = {
                        words.forEach { YouTubeSettings.removeHiddenKeyword(context, it) }
                        bump()
                    }
                )
            )
        }
        4 -> {
            val compat = YouTubeSettings.compatibilityMode(context)
            val codec = YouTubeSettings.codecPreference(context)
            val quality = YouTubeSettings.preferredHeight(context)
            val offset = YouTubeSettings.volumeOffsetDb(context)
            listOf(
                toggle("Autoplay next video", "When a video ends, play a related video or the next one in the list.", YouTubeSettings.autoplayNext(context)) {
                    YouTubeSettings.setAutoplayNext(context, it)
                },
                toggle("Autoplay in row order", "Play the next video to the right in the same row, instead of a related one. Needs Autoplay next video.", YouTubeSettings.autoplayRowOrder(context)) {
                    YouTubeSettings.setAutoplayRowOrder(context, it)
                },
                choice("Default quality", "The size to start at. You can still change it in the player.", YouTubeSettings.qualityLabel(quality)) {
                    val to = next(YouTubeSettings.qualityCycle(context), quality)
                    YouTubeSettings.setPreferredHeight(context, to)
                    YouTubeSettings.onUserSelectedQuality(context, to)
                    if (compat != "off" && YouTubeSettings.compatibilityMode(context) == "off") {
                        Toast.makeText(context, "Compatibility mode off for higher quality", Toast.LENGTH_SHORT).show()
                    }
                },
                choice("Video format", "Auto prefers VP9, then H.264. Pick H.264 if video stutters.", YouTubeSettings.codecLabel(codec)) {
                    val to = next(YouTubeSettings.codecChoices, codec)
                    YouTubeSettings.setCodecPreference(context, to)
                    YouTubeSettings.onUserSelectedCodec(context, to)
                },
                choice("Compatibility mode", YouTubeSettings.compatibilityDescription(context, compat), YouTubeSettings.compatibilityLabel(context, compat)) {
                    YouTubeSettings.setCompatibilityMode(context, when (compat) {
                        "auto" -> "on"
                        "on" -> "off"
                        else -> "auto"
                    })
                },
                toggle("Turn on subtitles automatically", "Start with your preferred subtitles when there are some.", YouTubeSettings.autoSubtitles(context)) {
                    YouTubeSettings.setAutoSubtitles(context, it)
                },
                toggle("Preview pictures when you seek", "A thumbnail above the seek bar while you scrub.", YouTubeSettings.seekPreviewEnabled(context)) {
                    YouTubeSettings.setSeekPreviewEnabled(context, it)
                },
                choice("Volume offset", "Makes OneTube quieter or louder than the other sections.", YouTubeSettings.volumeOffsetLabel(offset)) {
                    YouTubeSettings.setVolumeOffsetDb(context, next(YouTubeSettings.volumeOffsetChoices, offset))
                }
            )
        }
        5 -> {
            val on = YouTubeSettings.sponsorBlockEnabled(context)
            val categories = YouTubeSettings.sponsorCategoriesOn(context)
            buildList {
                add(toggle("Skip marked segments", "Jumps past them and shows what was skipped.", on) {
                    YouTubeSettings.setSponsorBlockEnabled(context, it)
                })
                if (on) {
                    add(toggle("Ask before skipping", "A card shows when a marked part starts; OK skips it.", YouTubeSettings.sponsorAsk(context)) {
                        YouTubeSettings.setSponsorAsk(context, it)
                    })
                    add(toggle("Tell me when something is skipped", "A short message such as Skipped: Sponsor.", YouTubeSettings.sponsorNotice(context)) {
                        YouTubeSettings.setSponsorNotice(context, it)
                    })
                    YouTubeSettings.sponsorCategories.forEach { (key, label) ->
                        add(toggle(label, "Skip automatically", key in categories) {
                            YouTubeSettings.setSponsorCategory(context, key, it)
                        })
                    }
                }
            }
        }
        6 -> {
            val hidden = YouTubeSettings.hiddenControls(context)
            OneTubeControl.values().map { control ->
                val shown = control !in hidden
                SetRow(control.label, "", RowKind.TOGGLE, on = shown, run = {
                    YouTubeSettings.setControlShown(context, control, shown = !shown)
                    bump()
                })
            }
        }
        7 -> {
            val appearance = loadChatAppearance(context)
            fun update(change: ChatAppearance) = saveChatAppearance(change, context)
            listOf(
                choice("Position", "", chatPositionLabel(appearance.position)) {
                    update(appearance.copy(position = nextPosition(appearance.position)))
                },
                choice("Size", "", chatSizeLabel(appearance.size)) {
                    update(appearance.copy(size = nextSize(appearance.size)))
                },
                choice("Text colour", "", chatColorLabel(appearance.textColor)) {
                    update(appearance.copy(textColor = nextColor(appearance.textColor)))
                },
                choice("Name colour", "", chatColorLabel(appearance.nameColor)) {
                    update(appearance.copy(nameColor = nextColor(appearance.nameColor)))
                },
                choice("Background", "", "${appearance.backgroundOpacity}%") {
                    update(appearance.copy(backgroundOpacity = nextOpacity(appearance.backgroundOpacity)))
                }
            )
        }
        else -> listOf(
            SetRow("Accounts", "Switch or add an account, or sign out.", RowKind.ACTION, run = onAccounts),
            SetRow("More in Nuvio Settings", "Type hidden words, change the tab order, pick any region.", RowKind.ACTION, run = onNuvioSettings)
        )
    }
}
