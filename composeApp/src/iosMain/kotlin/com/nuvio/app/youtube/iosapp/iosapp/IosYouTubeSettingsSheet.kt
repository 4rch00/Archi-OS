package com.nuvio.app.youtube.iosapp

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nuvio.app.core.ui.PlatformBackHandler
import com.nuvio.app.music.MusicYouTubeAccount
import com.nuvio.app.music.openYouTubeActivatePage
import com.nuvio.app.youtube.YouTubeDeArrowRepository
import com.nuvio.app.youtube.YouTubeSettings
import com.nuvio.app.youtube.YtTab
import org.jetbrains.compose.resources.stringResource

/**
 * Full-screen OneTube settings overlay for iOS, backed by the shared [YouTubeSettings] store.
 * Every switch applies immediately; [onChanged] tells the screen behind it to re-read settings.
 * Only settings whose behaviour is wired in the iOS OneTube UI are listed here.
 */
@Composable
internal fun IosYouTubeSettingsSheet(
    onClose: () -> Unit,
    onChanged: () -> Unit = {},
) {
    PlatformBackHandler(enabled = true) { onClose() }

    // Bumped after every change so rows re-read what YouTubeSettings stored.
    var version by remember { mutableStateOf(0) }
    fun changed(block: () -> Unit) {
        block()
        version += 1
        onChanged()
    }
    @Suppress("UNUSED_EXPRESSION") version

    Box(
        Modifier
            .fillMaxSize()
            .background(YtIosColors.background)
            // Swallow taps so nothing behind the overlay reacts.
            .pointerInput(Unit) { detectTapGestures { } }
            .windowInsetsPadding(WindowInsets.safeDrawing),
    ) {
        Column(Modifier.fillMaxSize()) {
            Row(
                Modifier.fillMaxWidth().padding(start = 16.dp, end = 12.dp, top = 10.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "Settings",
                    color = YtIosColors.text,
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f),
                )
                IosPillButton(
                    text = "Done",
                    onClick = onClose,
                    accent = true,
                )
            }
            Column(
                Modifier
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp),
            ) {
                IosYouTubeAccountSection()

                IosSettingsSection(title = "Playback") {
                    IosSettingsSwitchRow(
                        title = "Autoplay next video",
                        description = "Play the next related video when one ends.",
                        checked = YouTubeSettings.autoplayNext(),
                        onCheckedChange = { on ->
                            changed { YouTubeSettings.setAutoplayNext(on) }
                        },
                    )
                    IosSettingsDivider()
                    IosSettingsSwitchRow(
                        title = "Preview videos in feeds",
                        description = "Play a short muted preview on the video in view in Home and Search.",
                        checked = YouTubeSettings.feedPreview(),
                        onCheckedChange = { on ->
                            changed { YouTubeSettings.setFeedPreview(on) }
                        },
                    )
                    IosSettingsDivider()
                    val height = YouTubeSettings.preferredHeight()
                    val choices = YouTubeSettings.qualityChoices
                    IosSettingsValueRow(
                        title = "Default quality",
                        description = "Highest quality picked when a video starts. Auto starts at 1080p.",
                        value = YouTubeSettings.qualityLabel(height),
                        onClick = {
                            val current = choices.indexOf(height)
                            val nextIndex = if (current >= 0) (current + 1) % choices.size else 0
                            changed { YouTubeSettings.setPreferredHeight(choices[nextIndex]) }
                        },
                    )
                    IosSettingsDivider()
                    IosSettingsSwitchRow(
                        title = "Hide Shorts",
                        description = "Leave Shorts out of Home and Search.",
                        checked = YouTubeSettings.hideShorts(),
                        onCheckedChange = { on ->
                            changed { YouTubeSettings.setHideShorts(on) }
                        },
                    )
                }

                IosSettingsSection(title = "Tabs") {
                    IosSettingsSwitchRow(
                        title = "Remember last tab",
                        description = "Open OneTube on the tab you used last.",
                        checked = YouTubeSettings.rememberLastTab(),
                        onCheckedChange = { on ->
                            changed { YouTubeSettings.setRememberLastTab(on) }
                        },
                    )
                    val visibleTabs = YouTubeSettings.visibleTabs()
                    YtTab.entries.forEach { tab ->
                        IosSettingsDivider()
                        val visible = tab in visibleTabs
                        IosSettingsSwitchRow(
                            title = tab.title,
                            description = when (tab) {
                                YtTab.HOME -> "Recommended videos and your subscriptions row."
                                YtTab.SUBSCRIPTIONS -> "New videos from channels you subscribe to (sign-in required)."
                                YtTab.HISTORY -> "Your YouTube watch history (local history while signed out)."
                                YtTab.PLAYLISTS -> "Playlists you created or saved on YouTube (sign-in required)."
                                YtTab.LIVE -> "Live streams and upcoming broadcasts."
                                YtTab.MUSIC -> "Popular music videos and channels."
                                YtTab.GAMING -> "Gaming videos and channels."
                                YtTab.NEWS -> "News videos and channels."
                                YtTab.SPORTS -> "Sports videos and channels."
                                YtTab.SHORTS -> "A grid of Shorts; tap one to open the vertical viewer."
                                YtTab.CHANNELS -> "Channels you subscribe to (sign-in required)."
                            },
                            checked = visible,
                            enabled = !visible || visibleTabs.size > 1,
                            onCheckedChange = { on ->
                                changed { YouTubeSettings.setTabVisible(tab, on) }
                            },
                        )
                    }
                }

                IosSettingsSection(title = "DeArrow") {
                    IosSettingsSwitchRow(
                        title = "DeArrow titles",
                        description = "Community-written titles in place of clickbait (DeArrow).",
                        checked = YouTubeSettings.deArrowTitles(),
                        onCheckedChange = { on ->
                            changed {
                                YouTubeSettings.setDeArrowTitles(on)
                                YouTubeDeArrowRepository.notifySettingsChanged()
                            }
                        },
                    )
                    IosSettingsDivider()
                    IosSettingsSwitchRow(
                        title = "DeArrow thumbnails",
                        description = "Thumbnails picked from the video itself (DeArrow).",
                        checked = YouTubeSettings.deArrowThumbnails(),
                        onCheckedChange = { on ->
                            changed {
                                YouTubeSettings.setDeArrowThumbnails(on)
                                YouTubeDeArrowRepository.notifySettingsChanged()
                            }
                        },
                    )
                }

                IosSettingsSection(title = "SponsorBlock") {
                    val sponsorBlockOn = YouTubeSettings.sponsorBlockEnabled()
                    IosSettingsSwitchRow(
                        title = "Skip marked parts",
                        description = "Sponsors, intros and other parts the community has marked.",
                        checked = sponsorBlockOn,
                        onCheckedChange = { on ->
                            changed { YouTubeSettings.setSponsorBlockEnabled(on) }
                        },
                    )
                    IosSettingsDivider()
                    IosSettingsSwitchRow(
                        title = "Ask before skipping",
                        description = "Show a Skip button instead of skipping on its own.",
                        checked = YouTubeSettings.sponsorAsk(),
                        enabled = sponsorBlockOn,
                        onCheckedChange = { on ->
                            changed { YouTubeSettings.setSponsorAsk(on) }
                        },
                    )
                    IosSettingsDivider()
                    IosSettingsSwitchRow(
                        title = "Show skip notice",
                        description = "Show a short notice when a part is skipped.",
                        checked = YouTubeSettings.sponsorNotice(),
                        enabled = sponsorBlockOn,
                        onCheckedChange = { on ->
                            changed { YouTubeSettings.setSponsorNotice(on) }
                        },
                    )
                    val enabledCategories = YouTubeSettings.sponsorCategoriesOn()
                    YouTubeSettings.sponsorCategories.forEach { (categoryId, labelRes) ->
                        IosSettingsDivider()
                        IosSettingsSwitchRow(
                            title = stringResource(labelRes),
                            checked = categoryId in enabledCategories,
                            enabled = sponsorBlockOn,
                            onCheckedChange = { on ->
                                changed { YouTubeSettings.setSponsorCategory(categoryId, on) }
                            },
                        )
                    }
                }

                Spacer(Modifier.height(24.dp))
            }
        }
    }
}

/**
 * OneTube's account panel: the same TV device-code sign-in and account switcher Music uses
 * ([MusicYouTubeAccount]), shown in the settings sheet so OneTube has an account entry point on
 * iOS. OneTube's feeds stay anonymous; signing in here drives the account's Music library/home
 * and the Nuvio One linked-account record.
 */
@Composable
private fun IosYouTubeAccountSection() {
    val account by MusicYouTubeAccount.state.collectAsState()
    val clipboard = LocalClipboardManager.current

    LaunchedEffect(Unit) { MusicYouTubeAccount.refresh() }

    IosSettingsSection(title = "Account") {
        val code = account.code
        when {
            code != null -> {
                IosAccountTextBlock(
                    title = "Sign in to YouTube",
                    description = "Enter this code on YouTube to finish signing in. This also signs in to Music.",
                )
                IosSettingsDivider()
                Column(
                    Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
                ) {
                    Text(
                        text = code,
                        color = YtIosColors.text,
                        fontSize = 28.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 1.sp,
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = "Waiting for you to approve it.",
                        color = YtIosColors.textSecondary,
                        fontSize = 12.sp,
                    )
                }
                val link = account.activateLink
                if (!link.isNullOrBlank()) {
                    IosSettingsDivider()
                    IosSettingsActionRow(
                        title = "Open YouTube",
                        description = "Opens the activation page in your browser.",
                        value = "Open",
                        accent = true,
                        onClick = { openYouTubeActivatePage(link) },
                    )
                }
                IosSettingsDivider()
                IosSettingsActionRow(
                    title = "Copy code",
                    value = "Copy",
                    onClick = { clipboard.setText(AnnotatedString(code)) },
                )
                IosSettingsDivider()
                IosSettingsActionRow(
                    title = "Cancel sign-in",
                    value = "Cancel",
                    onClick = { MusicYouTubeAccount.cancelSignIn() },
                )
            }
            !account.checked -> {
                IosAccountTextBlock(
                    title = "YouTube account",
                    description = "Checking sign-in…",
                )
            }
            account.signedIn -> {
                IosAccountTextBlock(
                    title = account.accountName ?: "YouTube account",
                    description = account.linkedAccount
                        ?.let { "Linked to Nuvio One as ${it.name}" }
                        ?: "Signed in on this device.",
                )
                account.accounts.forEach { item ->
                    IosSettingsDivider()
                    IosSettingsActionRow(
                        title = item.name,
                        description = item.detail,
                        value = if (item.selected) "Current" else "Switch",
                        accent = item.selected,
                        enabled = !item.selected,
                        onClick = { MusicYouTubeAccount.selectAccount(item.id) },
                    )
                }
                IosSettingsDivider()
                IosSettingsActionRow(
                    title = "Add another account",
                    value = "Add",
                    onClick = { MusicYouTubeAccount.startSignIn() },
                )
                if (account.linkedAccount == null) {
                    IosSettingsDivider()
                    IosSettingsActionRow(
                        title = "Link to Nuvio One",
                        description = "Remember this YouTube account on your Nuvio One profile.",
                        value = "Link",
                        onClick = { MusicYouTubeAccount.linkToNuvioOne() },
                    )
                }
                IosSettingsDivider()
                IosSettingsActionRow(
                    title = "Sign out of YouTube",
                    value = "Sign out",
                    onClick = { MusicYouTubeAccount.signOut() },
                )
                account.error?.let { message ->
                    IosSettingsDivider()
                    Text(
                        text = message,
                        color = YtIosColors.error,
                        fontSize = 12.sp,
                        lineHeight = 16.sp,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
                    )
                }
            }
            else -> {
                IosAccountTextBlock(
                    title = "YouTube account",
                    description = account.linkedAccount
                        ?.let { "Linked to Nuvio One as ${it.name}. Sign in on this device to use it." }
                        ?: "Sign in to sync your likes, playlists and personalised Music home. Also used by OneTube.",
                )
                account.error?.let { message ->
                    IosSettingsDivider()
                    Text(
                        text = message,
                        color = YtIosColors.error,
                        fontSize = 12.sp,
                        lineHeight = 16.sp,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
                    )
                }
                IosSettingsDivider()
                IosSettingsActionRow(
                    title = "Sign in with YouTube",
                    description = "Uses YouTube's TV code sign-in. Opens youtube.com/activate.",
                    value = "Sign in",
                    accent = true,
                    onClick = { MusicYouTubeAccount.startSignIn() },
                )
            }
        }
    }
}

@Composable
private fun IosAccountTextBlock(
    title: String,
    description: String? = null,
) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 11.dp)) {
        Text(
            text = title,
            color = YtIosColors.text,
            fontSize = 14.sp,
            fontWeight = FontWeight.Medium,
        )
        if (!description.isNullOrBlank()) {
            Spacer(Modifier.height(2.dp))
            Text(
                text = description,
                color = YtIosColors.textSecondary,
                fontSize = 11.sp,
                lineHeight = 15.sp,
            )
        }
    }
}

@Composable
private fun IosSettingsActionRow(
    title: String,
    value: String,
    onClick: () -> Unit,
    description: String? = null,
    accent: Boolean = false,
    enabled: Boolean = true,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                text = title,
                color = if (enabled) YtIosColors.text else YtIosColors.textSecondary,
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 2,
            )
            if (!description.isNullOrBlank()) {
                Spacer(Modifier.height(2.dp))
                Text(
                    text = description,
                    color = YtIosColors.textSecondary,
                    fontSize = 11.sp,
                    lineHeight = 15.sp,
                )
            }
        }
        Text(
            text = value,
            color = if (accent) YtIosColors.accent else if (enabled) YtIosColors.accent else YtIosColors.textMuted,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            textAlign = TextAlign.End,
        )
    }
}

@Composable
private fun IosSettingsSection(
    title: String,
    content: @Composable ColumnScope.() -> Unit,
) {
    Text(
        text = title,
        color = YtIosColors.textSecondary,
        fontSize = 12.sp,
        fontWeight = FontWeight.Bold,
        letterSpacing = 0.5.sp,
        modifier = Modifier.padding(start = 4.dp, top = 18.dp, bottom = 8.dp),
    )
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(YtIosColors.surface)
            .border(1.dp, YtIosColors.border, RoundedCornerShape(14.dp)),
    ) {
        content()
    }
}

@Composable
private fun IosSettingsDivider() {
    Box(
        Modifier
            .fillMaxWidth()
            .padding(start = 14.dp)
            .height(1.dp)
            .background(YtIosColors.border.copy(alpha = 0.7f)),
    )
}

@Composable
private fun IosSettingsSwitchRow(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    description: String? = null,
    enabled: Boolean = true,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(enabled = enabled) { onCheckedChange(!checked) }
            .padding(horizontal = 14.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                text = title,
                color = if (enabled) YtIosColors.text else YtIosColors.textMuted,
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium,
            )
            if (!description.isNullOrBlank()) {
                Spacer(Modifier.height(2.dp))
                Text(
                    text = description,
                    color = if (enabled) YtIosColors.textSecondary else YtIosColors.textMuted,
                    fontSize = 11.sp,
                    lineHeight = 15.sp,
                )
            }
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            enabled = enabled,
            colors = SwitchDefaults.colors(
                checkedThumbColor = Color.White,
                checkedTrackColor = YtIosColors.accent,
                checkedBorderColor = YtIosColors.accent,
                uncheckedThumbColor = YtIosColors.textSecondary,
                uncheckedTrackColor = YtIosColors.surfaceRaised,
                uncheckedBorderColor = YtIosColors.border,
            ),
        )
    }
}

@Composable
private fun IosSettingsValueRow(
    title: String,
    value: String,
    onClick: () -> Unit,
    description: String? = null,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                text = title,
                color = YtIosColors.text,
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium,
            )
            if (!description.isNullOrBlank()) {
                Spacer(Modifier.height(2.dp))
                Text(
                    text = description,
                    color = YtIosColors.textSecondary,
                    fontSize = 11.sp,
                    lineHeight = 15.sp,
                )
            }
        }
        Text(
            text = value,
            color = YtIosColors.accent,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            textAlign = TextAlign.End,
        )
    }
}
