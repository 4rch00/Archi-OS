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
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Share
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
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nuvio.app.core.ui.PlatformBackHandler
import com.nuvio.app.livetv.platform.liveTvJson
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * Local backup export and restore for the iOS Live TV screen (Settings → Backup & restore).
 *
 * The payload is the same snapshot the app syncs between devices
 * ([com.nuvio.app.livetv.data.LiveTvPreferences.exportForSyncJson]): every exported top-level
 * key holds a `{ "t": type, "v": value }` entry. Export pretty-prints it for reading/sharing;
 * restore accepts either the pretty or the compact form.
 */

private val ltvBackupPrettyJson = Json {
    prettyPrint = true
    isLenient = true
    ignoreUnknownKeys = true
}

/** Top-level keys that mark an exported Live TV setup (at least one must be present). */
private val LTV_BACKUP_MARKER_KEYS = setOf(
    "playlists", "epg_sources", "favorites", "hidden_channels", "hidden_groups",
    "locked_groups", "reminders", "channel_names", "group_names", "epg_overrides",
    "clock_24h", "parental_pin", "show_channel_logos", "vod_sorts", "sports", "sports_mine",
    "music_liked", "music_playlists", "_sync_known_keys", "custom_channels",
)

/** The entry types [com.nuvio.app.livetv.data.LiveTvPreferences.exportForSyncJson] writes. */
private val LTV_BACKUP_ENTRY_TYPES = setOf("b", "i", "l", "s", "str")

/** Preview cap so a very large backup (e.g. with a big Music library) stays light to draw. */
private const val LTV_BACKUP_PREVIEW_CHARS = 6000

/** What a backup snapshot holds, for the export summary and the restore confirmation. */
internal data class LtvBackupContents(
    val playlists: Int = 0,
    val guides: Int = 0,
    val favorites: Int = 0,
    val hasMusic: Boolean = false,
) {
    val hasSources: Boolean get() = playlists > 0 || guides > 0

    /** "3 playlists · 1 guide source · 12 favorites · Liked Songs and Music playlists" (may be empty). */
    fun summary(): String {
        val parts = ArrayList<String>()
        if (playlists > 0) parts += "$playlists playlist${if (playlists == 1) "" else "s"}"
        if (guides > 0) parts += "$guides guide source${if (guides == 1) "" else "s"}"
        if (favorites > 0) parts += "$favorites favorite${if (favorites == 1) "" else "s"}"
        if (hasMusic) parts += "Liked Songs and Music playlists"
        return parts.joinToString(" · ")
    }
}

/** Pretty JSON for the shared backup text (compact JSON if pretty-printing ever fails). */
internal fun ltvBackupPretty(data: JsonObject): String =
    runCatching { ltvBackupPrettyJson.encodeToString(JsonObject.serializer(), data) }
        .getOrElse { data.toString() }

/**
 * Parses pasted backup text. Returns null unless it is one non-empty JSON object whose entries
 * all look like `{ "t": ..., "v": ... }` and that carries at least one Live TV key, so random
 * JSON (or a different app's backup) is rejected before it can replace anything.
 */
internal fun ltvParseBackupJson(raw: String): JsonObject? {
    val text = raw.removePrefix("\uFEFF").trim()
    if (text.isEmpty()) return null
    val obj = runCatching { liveTvJson.parseToJsonElement(text) as? JsonObject }.getOrNull() ?: return null
    if (obj.isEmpty()) return null
    val entriesLookRight = obj.values.all { element ->
        val entry = element as? JsonObject ?: return@all false
        val type = (entry["t"] as? JsonPrimitive)?.contentOrNull
        type != null && type in LTV_BACKUP_ENTRY_TYPES && entry.containsKey("v")
    }
    if (!entriesLookRight) return null
    val hasKnownKey = obj.keys.any { key ->
        key in LTV_BACKUP_MARKER_KEYS ||
            key.startsWith("custom_channels") ||
            key.startsWith("favorites_p")
    }
    return if (hasKnownKey) obj else null
}

/** Counts playlists, guide sources, favorites and the Music library in a backup snapshot. */
internal fun ltvBackupContents(data: JsonObject): LtvBackupContents {
    fun rawEntry(key: String): String? =
        ((data[key] as? JsonObject)?.get("v") as? JsonPrimitive)?.contentOrNull

    fun arraySize(key: String): Int {
        val raw = rawEntry(key) ?: return 0
        return runCatching { (liveTvJson.parseToJsonElement(raw) as? JsonArray)?.size ?: 0 }.getOrDefault(0)
    }

    fun isFavoritesKey(key: String): Boolean =
        key == "favorites" || (key.startsWith("favorites_p") && key.removePrefix("favorites_p").toIntOrNull() != null)

    val playlists = arraySize("playlists")
    val guides = arraySize("epg_sources")
    val favorites = data.keys.filter { isFavoritesKey(it) }.sumOf { arraySize(it) }
    val liked = arraySize("music_liked")
    val musicPlaylists = arraySize("music_playlists")
    return LtvBackupContents(
        playlists = playlists,
        guides = guides,
        favorites = favorites,
        hasMusic = liked > 0 || musicPlaylists > 0,
    )
}

// ---- Export dialog -----------------------------------------------------------

/** Shows the finished backup: what's inside, a scrollable preview, and Share / Close. */
@Composable
internal fun IosLiveTvBackupExportDialog(
    json: String,
    contents: LtvBackupContents,
    onShare: () -> Unit,
    onDismiss: () -> Unit,
) {
    PlatformBackHandler(enabled = true) { onDismiss() }
    val truncated = json.length > LTV_BACKUP_PREVIEW_CHARS
    val preview = remember(json) {
        if (json.length > LTV_BACKUP_PREVIEW_CHARS) json.take(LTV_BACKUP_PREVIEW_CHARS) + "\n…" else json
    }
    val summary = contents.summary()
    val facts = if (summary.isBlank()) "${json.length} characters" else "$summary · ${json.length} characters"

    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.68f))
            .clickable(onClick = onDismiss)
            .padding(horizontal = 20.dp, vertical = 24.dp),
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
                .verticalScroll(rememberScrollState())
                .padding(20.dp),
        ) {
            Text(
                text = "Backup ready",
                color = LiveTvIosColors.text,
                fontSize = 17.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(Modifier.height(6.dp))
            Text(
                text = "Share the backup text to keep a copy or to move your Live TV setup to another device " +
                    "(Settings → Backup & restore → Restore backup).",
                color = LiveTvIosColors.textSecondary,
                fontSize = 12.sp,
                lineHeight = 17.sp,
            )
            Spacer(Modifier.height(10.dp))
            Text(
                text = facts,
                color = LiveTvIosColors.text,
                fontSize = 12.sp,
                lineHeight = 17.sp,
                fontWeight = FontWeight.Medium,
            )
            Spacer(Modifier.height(10.dp))
            LtvBackupNote(
                title = "Included",
                text = "Playlists (M3U, Xtream, Stalker) and guide (EPG) sources, settings, favorites, hidden " +
                    "channels and groups, renames and channel edits, group order and custom groups, guide " +
                    "assignments, reminders, parental PIN, On Demand and Sports preferences, custom 24/7 " +
                    "channels, and your Liked Songs and Music playlists if you have any.",
            )
            Spacer(Modifier.height(8.dp))
            LtvBackupNote(
                title = "Not included",
                text = "Recordings and their files, scheduled recordings, series rules, download status and " +
                    "what this device last watched.",
            )
            Spacer(Modifier.height(8.dp))
            LtvBackupNote(
                title = "Keep it private",
                text = "The backup is plain text and not encrypted: Xtream usernames and passwords, portal " +
                    "MAC addresses and your parental PIN are inside. Share it only with people you trust.",
                warning = true,
            )
            Spacer(Modifier.height(12.dp))
            Text(
                text = if (truncated) {
                    "Preview (first $LTV_BACKUP_PREVIEW_CHARS of ${json.length} characters — Share sends the whole backup)"
                } else {
                    "Preview (selectable)"
                },
                color = LiveTvIosColors.textSecondary,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = 0.4.sp,
            )
            Spacer(Modifier.height(6.dp))
            val previewShape = RoundedCornerShape(10.dp)
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(170.dp)
                    .clip(previewShape)
                    .background(LiveTvIosColors.field)
                    .border(1.dp, LiveTvIosColors.border, previewShape),
            ) {
                SelectionContainer {
                    Box(
                        Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState())
                            .padding(10.dp),
                    ) {
                        Text(
                            text = preview,
                            color = LiveTvIosColors.textSecondary,
                            fontSize = 10.sp,
                            lineHeight = 14.sp,
                        )
                    }
                }
            }
            Spacer(Modifier.height(16.dp))
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                LtvPillButton(text = "Close", onClick = onDismiss)
                LtvPillButton(
                    text = "Share",
                    onClick = onShare,
                    icon = Icons.Default.Share,
                    accent = true,
                )
            }
        }
    }
}

@Composable
private fun LtvBackupNote(
    title: String,
    text: String,
    warning: Boolean = false,
) {
    Column(Modifier.fillMaxWidth()) {
        Text(
            text = title,
            color = if (warning) LiveTvIosColors.favorite else LiveTvIosColors.text,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
        )
        Spacer(Modifier.height(2.dp))
        Text(
            text = text,
            color = LiveTvIosColors.textSecondary,
            fontSize = 11.sp,
            lineHeight = 15.sp,
        )
    }
}

// ---- Import dialog -----------------------------------------------------------

/** Paste-a-backup dialog; the text and error live in the caller so cancel/confirm keeps them. */
@Composable
internal fun IosLiveTvBackupImportDialog(
    text: String,
    onTextChange: (String) -> Unit,
    error: String?,
    onDismiss: () -> Unit,
    onRestore: () -> Unit,
) {
    PlatformBackHandler(enabled = true) { onDismiss() }
    val ready = text.isNotBlank()

    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.68f))
            .clickable(onClick = onDismiss)
            .imePadding()
            .padding(horizontal = 20.dp, vertical = 24.dp),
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
                .verticalScroll(rememberScrollState())
                .padding(20.dp),
        ) {
            Text(
                text = "Restore backup",
                color = LiveTvIosColors.text,
                fontSize = 17.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(Modifier.height(6.dp))
            Text(
                text = "Paste a Live TV backup made with Export backup (or shared from another device). " +
                    "You'll be asked to confirm before anything on this device is replaced.",
                color = LiveTvIosColors.textSecondary,
                fontSize = 12.sp,
                lineHeight = 17.sp,
            )
            Spacer(Modifier.height(12.dp))
            LtvBackupJsonField(
                label = "Backup JSON",
                value = text,
                onValueChange = onTextChange,
                placeholder = "Paste the backup text here…",
                isError = !error.isNullOrBlank(),
                supportingText = error ?: "The backup replaces your Live TV sources and settings on this device.",
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(16.dp))
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                LtvPillButton(text = "Cancel", onClick = onDismiss)
                LtvPillButton(
                    text = "Restore",
                    onClick = onRestore,
                    accent = true,
                    enabled = ready,
                )
            }
        }
    }
}

/**
 * Multiline dark text field styled like [LtvTextField], with the same tap-to-edit handling used
 * by the other iOS Live TV fields. The box is a fixed height and the text scrolls inside it.
 */
@Composable
private fun LtvBackupJsonField(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    placeholder: String = "",
    isError: Boolean = false,
    supportingText: String? = null,
) {
    val keyboard = LocalSoftwareKeyboardController.current
    val fieldFocus = remember { FocusRequester() }
    var focused by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(10.dp)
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
                .height(170.dp)
                .clip(shape)
                .background(LiveTvIosColors.field)
                .border(
                    1.dp,
                    when {
                        isError -> LiveTvIosColors.error
                        focused -> LiveTvIosColors.accent
                        else -> LiveTvIosColors.border
                    },
                    shape,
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
                .padding(horizontal = 12.dp, vertical = 10.dp),
        ) {
            if (value.isEmpty() && placeholder.isNotEmpty()) {
                Text(
                    text = placeholder,
                    color = LiveTvIosColors.textMuted,
                    fontSize = 12.sp,
                    lineHeight = 16.sp,
                )
            }
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                singleLine = false,
                readOnly = !editing,
                textStyle = TextStyle(color = LiveTvIosColors.text, fontSize = 12.sp, lineHeight = 16.sp),
                cursorBrush = SolidColor(LiveTvIosColors.accent),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Default),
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
