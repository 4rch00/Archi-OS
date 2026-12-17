package com.nuvio.app.livetv.iosapp

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.nuvio.app.core.ui.PlatformBackHandler
import com.nuvio.app.livetv.model.LiveChannel

/** Dark palette shared by the iOS Live TV screens (matches the OneTube iOS look). */
internal object LiveTvIosColors {
    val background = Color(0xFF0B0B0F)
    val surface = Color(0xFF17171D)
    val surfaceRaised = Color(0xFF22222B)
    val field = Color(0xFF101016)
    val border = Color(0xFF2C2C36)
    val text = Color(0xFFF5F5F7)
    val textSecondary = Color(0xFFA9A9B8)
    val textMuted = Color(0xFF6E6E7C)
    val accent = Color(0xFFE53935)
    val live = Color(0xFFE53935)
    val favorite = Color(0xFFFFC107)
    val error = Color(0xFFFF6B6B)
}

/** A short-lived message shown under the Live TV header (success or error). */
internal data class LtvBanner(
    val text: String,
    val isError: Boolean = false,
)

// ---- Buttons and chips -------------------------------------------------------

@Composable
internal fun LtvPillButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    accent: Boolean = false,
    enabled: Boolean = true,
    backgroundOverride: Color? = null,
) {
    val shape = RoundedCornerShape(50)
    val filled = accent || backgroundOverride != null
    val background = when {
        !enabled -> LiveTvIosColors.surface
        backgroundOverride != null -> backgroundOverride
        accent -> LiveTvIosColors.accent
        else -> LiveTvIosColors.surfaceRaised
    }
    val foreground = when {
        !enabled -> LiveTvIosColors.textMuted
        filled -> Color.White
        else -> LiveTvIosColors.text
    }
    Row(
        modifier
            .clip(shape)
            .background(background)
            .border(1.dp, if (filled && enabled) Color.Transparent else LiveTvIosColors.border, shape)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (icon != null) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = foreground,
                modifier = Modifier.size(15.dp),
            )
        }
        Text(
            text = text,
            color = foreground,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
        )
    }
}

/** Rounded filter chip used for the group bar and the add-source mode picker. */
@Composable
internal fun LtvGroupChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    count: Int? = null,
    showCount: Boolean = true,
    icon: ImageVector? = null,
) {
    val shape = RoundedCornerShape(50)
    val background = if (selected) LiveTvIosColors.accent else LiveTvIosColors.surface
    val foreground = if (selected) Color.White else LiveTvIosColors.textSecondary
    Row(
        modifier
            .clip(shape)
            .background(background)
            .border(1.dp, if (selected) Color.Transparent else LiveTvIosColors.border, shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        if (icon != null) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = foreground,
                modifier = Modifier.size(13.dp),
            )
        }
        Text(
            text = label,
            color = foreground,
            fontSize = 12.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.widthIn(max = 180.dp),
        )
        if (showCount && count != null) {
            Text(
                text = count.toString(),
                color = if (selected) Color.White.copy(alpha = 0.8f) else LiveTvIosColors.textMuted,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
            )
        }
    }
}

@Composable
internal fun LtvTag(
    text: String,
    modifier: Modifier = Modifier,
    background: Color = LiveTvIosColors.surfaceRaised,
    foreground: Color = LiveTvIosColors.textSecondary,
) {
    Box(
        modifier
            .clip(RoundedCornerShape(4.dp))
            .background(background)
            .padding(horizontal = 6.dp, vertical = 2.dp),
    ) {
        Text(
            text = text,
            color = foreground,
            fontSize = 9.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 0.5.sp,
            maxLines = 1,
        )
    }
}

@Composable
internal fun LtvLiveBadge(modifier: Modifier = Modifier) {
    Row(
        modifier
            .clip(RoundedCornerShape(4.dp))
            .background(LiveTvIosColors.live)
            .padding(horizontal = 6.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(5.dp).clip(CircleShape).background(Color.White))
        Spacer(Modifier.width(4.dp))
        Text(
            text = "LIVE",
            color = Color.White,
            fontSize = 9.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 0.6.sp,
            maxLines = 1,
        )
    }
}

// ---- Full-area states --------------------------------------------------------

@Composable
internal fun LtvLoadingState(
    modifier: Modifier = Modifier,
    label: String = "Loading…",
) {
    Column(
        modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        CircularProgressIndicator(
            color = LiveTvIosColors.accent,
            strokeWidth = 3.dp,
            modifier = Modifier.size(34.dp),
        )
        if (label.isNotBlank()) {
            Spacer(Modifier.height(12.dp))
            Text(
                text = label,
                color = LiveTvIosColors.textSecondary,
                fontSize = 13.sp,
                textAlign = TextAlign.Center,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
internal fun LtvEmptyState(
    icon: ImageVector,
    title: String,
    message: String,
    modifier: Modifier = Modifier,
    actionText: String? = null,
    actionIcon: ImageVector? = null,
    onAction: (() -> Unit)? = null,
) {
    Column(
        modifier.fillMaxSize().padding(horizontal = 32.dp, vertical = 24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier.size(64.dp).clip(CircleShape).background(LiveTvIosColors.surface),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = LiveTvIosColors.textMuted,
                modifier = Modifier.size(30.dp),
            )
        }
        Spacer(Modifier.height(14.dp))
        Text(
            text = title,
            color = LiveTvIosColors.text,
            fontSize = 17.sp,
            fontWeight = FontWeight.SemiBold,
            textAlign = TextAlign.Center,
        )
        if (message.isNotBlank()) {
            Spacer(Modifier.height(6.dp))
            Text(
                text = message,
                color = LiveTvIosColors.textSecondary,
                fontSize = 13.sp,
                lineHeight = 18.sp,
                textAlign = TextAlign.Center,
            )
        }
        if (actionText != null && onAction != null) {
            Spacer(Modifier.height(16.dp))
            LtvPillButton(
                text = actionText,
                onClick = onAction,
                icon = actionIcon,
                accent = true,
            )
        }
    }
}

@Composable
internal fun LtvErrorState(
    title: String,
    message: String,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    LtvEmptyState(
        icon = Icons.Default.Warning,
        title = title,
        message = message,
        modifier = modifier,
        actionText = "Retry",
        actionIcon = Icons.Default.Refresh,
        onAction = onRetry,
    )
}

/** Compact empty card for a section inside a scrolling list (e.g. playlists with no sources yet). */
@Composable
internal fun LtvInlineEmptyCard(
    title: String,
    message: String,
    modifier: Modifier = Modifier,
    actionText: String? = null,
    actionIcon: ImageVector? = null,
    onAction: (() -> Unit)? = null,
) {
    val shape = RoundedCornerShape(14.dp)
    Column(
        modifier
            .fillMaxWidth()
            .clip(shape)
            .background(LiveTvIosColors.surface)
            .border(1.dp, LiveTvIosColors.border, shape)
            .padding(16.dp),
    ) {
        Text(
            text = title,
            color = LiveTvIosColors.text,
            fontSize = 15.sp,
            fontWeight = FontWeight.SemiBold,
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = message,
            color = LiveTvIosColors.textSecondary,
            fontSize = 12.sp,
            lineHeight = 17.sp,
        )
        if (actionText != null && onAction != null) {
            Spacer(Modifier.height(12.dp))
            LtvPillButton(
                text = actionText,
                onClick = onAction,
                icon = actionIcon,
                accent = true,
            )
        }
    }
}

// ---- Inline banners ----------------------------------------------------------

/** Compact row with a spinner for a refresh that is running while old content stays on screen. */
@Composable
internal fun LtvLoadingBanner(
    text: String,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(12.dp)
    Row(
        modifier
            .fillMaxWidth()
            .clip(shape)
            .background(LiveTvIosColors.surface)
            .border(1.dp, LiveTvIosColors.border, shape)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        CircularProgressIndicator(
            color = LiveTvIosColors.accent,
            strokeWidth = 2.dp,
            modifier = Modifier.size(16.dp),
        )
        Text(
            text = text,
            color = LiveTvIosColors.textSecondary,
            fontSize = 12.sp,
            lineHeight = 16.sp,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
    }
}

/** Compact warning for a failed playlist refresh while other content is still shown. */
@Composable
internal fun LtvErrorBanner(
    text: String,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(12.dp)
    Row(
        modifier
            .fillMaxWidth()
            .clip(shape)
            .background(LiveTvIosColors.surface)
            .border(1.dp, LiveTvIosColors.error.copy(alpha = 0.4f), shape)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            text = text,
            color = LiveTvIosColors.error,
            fontSize = 12.sp,
            lineHeight = 16.sp,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        LtvPillButton(text = "Retry", onClick = onRetry, icon = Icons.Default.Refresh)
    }
}

/** The transient message bar shown under the header; dismisses itself or via the close button. */
@Composable
internal fun LtvBannerBar(
    banner: LtvBanner,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(12.dp)
    Row(
        modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp)
            .clip(shape)
            .background(if (banner.isError) Color(0xFF2A1517) else LiveTvIosColors.surfaceRaised)
            .border(
                1.dp,
                if (banner.isError) LiveTvIosColors.error.copy(alpha = 0.5f) else LiveTvIosColors.border,
                shape,
            )
            .padding(start = 12.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(
            imageVector = if (banner.isError) Icons.Default.Warning else Icons.Default.Info,
            contentDescription = null,
            tint = if (banner.isError) LiveTvIosColors.error else LiveTvIosColors.textSecondary,
            modifier = Modifier.size(16.dp),
        )
        Text(
            text = banner.text,
            color = if (banner.isError) Color(0xFFFFD5D5) else LiveTvIosColors.text,
            fontSize = 12.sp,
            lineHeight = 16.sp,
            modifier = Modifier.weight(1f),
        )
        Box(
            Modifier.size(30.dp).clip(CircleShape).clickable(onClick = onDismiss),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Default.Close,
                contentDescription = "Dismiss",
                tint = LiveTvIosColors.textSecondary,
                modifier = Modifier.size(15.dp),
            )
        }
    }
}

// ---- Text input --------------------------------------------------------------

/**
 * Search field with the Music/OneTube iOS touch handling: a tap starts editing, requests focus
 * and shows the keyboard (also when tapping again after the keyboard was dismissed).
 */
@Composable
internal fun LtvSearchField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
) {
    val keyboard = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current
    val fieldFocus = remember { FocusRequester() }
    var focused by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(24.dp)
    Row(
        modifier
            .height(44.dp)
            .clip(shape)
            .background(LiveTvIosColors.surface)
            .border(
                1.dp,
                if (focused) LiveTvIosColors.accent.copy(alpha = 0.85f) else LiveTvIosColors.border,
                shape,
            )
            .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = Icons.Default.Search,
            contentDescription = null,
            tint = LiveTvIosColors.textSecondary,
            modifier = Modifier.size(18.dp),
        )
        Spacer(Modifier.width(8.dp))
        Box(
            Modifier
                .weight(1f)
                .pointerInput(Unit) {
                    awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                        if (!editing) {
                            editing = true
                            runCatching { fieldFocus.requestFocus() }
                        }
                        keyboard?.show()
                    }
                },
            contentAlignment = Alignment.CenterStart,
        ) {
            if (value.isEmpty()) {
                Text(
                    text = placeholder,
                    color = LiveTvIosColors.textMuted,
                    fontSize = 14.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                singleLine = true,
                readOnly = !editing,
                textStyle = TextStyle(color = LiveTvIosColors.text, fontSize = 14.sp),
                cursorBrush = SolidColor(LiveTvIosColors.accent),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(
                    onSearch = {
                        editing = false
                        keyboard?.hide()
                        focusManager.clearFocus()
                    },
                    onDone = {
                        editing = false
                        keyboard?.hide()
                        focusManager.clearFocus()
                    },
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .focusRequester(fieldFocus)
                    .onFocusChanged {
                        focused = it.isFocused
                        if (it.isFocused) {
                            if (editing) keyboard?.show()
                        } else {
                            editing = false
                        }
                    },
            )
        }
        if (value.isNotEmpty()) {
            Spacer(Modifier.width(6.dp))
            Box(
                Modifier.size(28.dp).clip(CircleShape).clickable { onValueChange("") },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Default.Close,
                    contentDescription = "Clear search",
                    tint = LiveTvIosColors.textSecondary,
                    modifier = Modifier.size(15.dp),
                )
            }
        }
    }
}

/** Labelled dark text field for the add-source form (tap to edit, like `MusicTextField` on iOS). */
@Composable
internal fun LtvTextField(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    placeholder: String = "",
    password: Boolean = false,
    keyboardType: KeyboardType = KeyboardType.Text,
    isError: Boolean = false,
    supportingText: String? = null,
) {
    val keyboard = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current
    val fieldFocus = remember { FocusRequester() }
    var focused by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf(false) }
    val finishEditing: () -> Unit = {
        editing = false
        keyboard?.hide()
        focusManager.clearFocus()
    }
    Column(modifier) {
        Text(
            text = label,
            color = LiveTvIosColors.textSecondary,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            letterSpacing = 0.4.sp,
        )
        Spacer(Modifier.height(6.dp))
        Box(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .background(LiveTvIosColors.field)
                .border(
                    1.dp,
                    when {
                        isError -> LiveTvIosColors.error
                        focused -> LiveTvIosColors.accent
                        else -> LiveTvIosColors.border
                    },
                    RoundedCornerShape(10.dp),
                )
                .pointerInput(Unit) {
                    awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                        if (!editing) {
                            editing = true
                            runCatching { fieldFocus.requestFocus() }
                        }
                        keyboard?.show()
                    }
                }
                .padding(horizontal = 12.dp, vertical = 12.dp),
            contentAlignment = Alignment.CenterStart,
        ) {
            if (value.isEmpty() && placeholder.isNotEmpty()) {
                Text(
                    text = placeholder,
                    color = LiveTvIosColors.textMuted,
                    fontSize = 14.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                singleLine = true,
                readOnly = !editing,
                textStyle = TextStyle(color = LiveTvIosColors.text, fontSize = 14.sp),
                cursorBrush = SolidColor(LiveTvIosColors.accent),
                visualTransformation = if (password) {
                    PasswordVisualTransformation()
                } else {
                    VisualTransformation.None
                },
                keyboardOptions = KeyboardOptions(keyboardType = keyboardType, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(
                    onDone = { finishEditing() },
                    onGo = { finishEditing() },
                    onSend = { finishEditing() },
                    onSearch = { finishEditing() },
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .focusRequester(fieldFocus)
                    .onFocusChanged {
                        focused = it.isFocused
                        if (it.isFocused) {
                            if (editing) keyboard?.show()
                        } else {
                            editing = false
                        }
                    },
            )
        }
        if (!supportingText.isNullOrBlank()) {
            Spacer(Modifier.height(5.dp))
            Text(
                text = supportingText,
                color = if (isError) LiveTvIosColors.error else LiveTvIosColors.textMuted,
                fontSize = 11.sp,
                lineHeight = 15.sp,
            )
        }
    }
}

// ---- Settings rows -----------------------------------------------------------

@Composable
internal fun LtvSettingsSection(
    title: String,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(modifier.fillMaxWidth()) {
        Text(
            text = title,
            color = LiveTvIosColors.textSecondary,
            fontSize = 12.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 0.5.sp,
            modifier = Modifier.padding(start = 4.dp, top = 18.dp, bottom = 8.dp),
        )
        Column(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(LiveTvIosColors.surface)
                .border(1.dp, LiveTvIosColors.border, RoundedCornerShape(14.dp)),
            content = content,
        )
    }
}

@Composable
internal fun LtvDivider() {
    Box(
        Modifier
            .fillMaxWidth()
            .padding(start = 14.dp)
            .height(1.dp)
            .background(LiveTvIosColors.border.copy(alpha = 0.7f)),
    )
}

@Composable
internal fun LtvSwitchRow(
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
                color = if (enabled) LiveTvIosColors.text else LiveTvIosColors.textMuted,
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium,
            )
            if (!description.isNullOrBlank()) {
                Spacer(Modifier.height(2.dp))
                Text(
                    text = description,
                    color = if (enabled) LiveTvIosColors.textSecondary else LiveTvIosColors.textMuted,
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
                checkedTrackColor = LiveTvIosColors.accent,
                checkedBorderColor = LiveTvIosColors.accent,
                uncheckedThumbColor = LiveTvIosColors.textSecondary,
                uncheckedTrackColor = LiveTvIosColors.surfaceRaised,
                uncheckedBorderColor = LiveTvIosColors.border,
            ),
        )
    }
}

@Composable
internal fun LtvInfoRow(
    title: String,
    value: String,
    description: String? = null,
) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                text = title,
                color = LiveTvIosColors.text,
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium,
            )
            if (!description.isNullOrBlank()) {
                Spacer(Modifier.height(2.dp))
                Text(
                    text = description,
                    color = LiveTvIosColors.textSecondary,
                    fontSize = 11.sp,
                    lineHeight = 15.sp,
                )
            }
        }
        Text(
            text = value,
            color = LiveTvIosColors.textSecondary,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.End,
            modifier = Modifier.widthIn(max = 190.dp),
        )
    }
}

// ---- Confirm dialog ----------------------------------------------------------

/** Centered in-screen confirmation card (drawn above everything, dims the background). */
@Composable
internal fun LtvConfirmDialog(
    title: String,
    message: String,
    confirmText: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    destructive: Boolean = false,
) {
    PlatformBackHandler(enabled = true) { onDismiss() }
    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.68f))
            .clickable(onClick = onDismiss)
            .padding(horizontal = 28.dp),
        contentAlignment = Alignment.Center,
    ) {
        val shape = RoundedCornerShape(18.dp)
        Column(
            Modifier
                .fillMaxWidth()
                .clip(shape)
                .background(LiveTvIosColors.surface)
                .border(1.dp, LiveTvIosColors.border, shape)
                // Swallow taps on the card so they don't reach the dimmed backdrop.
                .pointerInput(Unit) { detectTapGestures { } }
                .padding(20.dp),
        ) {
            Text(
                text = title,
                color = LiveTvIosColors.text,
                fontSize = 17.sp,
                fontWeight = FontWeight.SemiBold,
            )
            if (message.isNotBlank()) {
                Spacer(Modifier.height(8.dp))
                Text(
                    text = message,
                    color = LiveTvIosColors.textSecondary,
                    fontSize = 13.sp,
                    lineHeight = 18.sp,
                )
            }
            Spacer(Modifier.height(18.dp))
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                LtvPillButton(text = "Cancel", onClick = onDismiss)
                LtvPillButton(
                    text = confirmText,
                    onClick = onConfirm,
                    accent = true,
                    backgroundOverride = if (destructive) LiveTvIosColors.error else null,
                )
            }
        }
    }
}

// ---- Channel row -------------------------------------------------------------

/** "#12 · Sports" subtitle under a channel name; the number is left out when [showNumber] is off. */
internal fun liveTvChannelSubtitle(channel: LiveChannel, showNumber: Boolean): String =
    listOfNotNull(
        if (showNumber && channel.number > 0) "#${channel.number}" else null,
        channel.group.takeIf { it.isNotBlank() },
    ).joinToString(" · ")

/**
 * One channel in the Channels list (and in the player's channel switcher).
 *
 * When [onToggleFavorite] is given a star button shows whether the channel is a favorite
 * ([isFavorite]) and toggles it; when [onHide] is given a "more" button asks to hide the channel.
 * Both buttons sit beside the row and don't open the channel themselves.
 */
@Composable
internal fun LtvChannelRow(
    channel: LiveChannel,
    showLogo: Boolean,
    showNumber: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    isFavorite: Boolean = false,
    onToggleFavorite: (() -> Unit)? = null,
    onHide: (() -> Unit)? = null,
) {
    Row(
        modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            Modifier.size(46.dp).clip(RoundedCornerShape(10.dp)).background(LiveTvIosColors.surface),
            contentAlignment = Alignment.Center,
        ) {
            val logo = channel.logo
            if (showLogo && !logo.isNullOrBlank()) {
                AsyncImage(
                    model = logo,
                    contentDescription = null,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize().padding(4.dp),
                )
            } else {
                Text(
                    text = channel.name.trim().take(1).uppercase().ifBlank { "?" },
                    color = LiveTvIosColors.textSecondary,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
        }
        Column(Modifier.weight(1f)) {
            Text(
                text = channel.name.ifBlank { "Unnamed channel" },
                color = LiveTvIosColors.text,
                fontSize = 14.sp,
                lineHeight = 18.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            val subtitle = liveTvChannelSubtitle(channel, showNumber)
            if (subtitle.isNotBlank()) {
                Spacer(Modifier.height(2.dp))
                Text(
                    text = subtitle,
                    color = LiveTvIosColors.textSecondary,
                    fontSize = 11.sp,
                    lineHeight = 15.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            when {
                channel.addon != null -> LtvTag(text = "ADD-ON")
                channel.drm != null -> LtvTag(text = "DRM")
                else -> Icon(
                    imageVector = Icons.Default.PlayArrow,
                    contentDescription = null,
                    tint = LiveTvIosColors.textMuted,
                    modifier = Modifier.size(20.dp),
                )
            }
            if (onToggleFavorite != null) {
                Box(
                    Modifier
                        .size(36.dp)
                        .clip(CircleShape)
                        .clickable(onClick = onToggleFavorite),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = if (isFavorite) Icons.Default.Star else Icons.Default.StarBorder,
                        contentDescription = if (isFavorite) "Remove from favorites" else "Add to favorites",
                        tint = if (isFavorite) LiveTvIosColors.favorite else LiveTvIosColors.textMuted,
                        modifier = Modifier.size(21.dp),
                    )
                }
            }
            if (onHide != null) {
                Box(
                    Modifier
                        .size(36.dp)
                        .clip(CircleShape)
                        .clickable(onClick = onHide),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Default.MoreVert,
                        contentDescription = "Hide channel",
                        tint = LiveTvIosColors.textSecondary,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
        }
    }
}
