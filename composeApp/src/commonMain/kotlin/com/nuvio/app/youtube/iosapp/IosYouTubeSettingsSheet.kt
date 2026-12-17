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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nuvio.app.core.ui.PlatformBackHandler
import com.nuvio.app.youtube.YouTubeSettings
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
