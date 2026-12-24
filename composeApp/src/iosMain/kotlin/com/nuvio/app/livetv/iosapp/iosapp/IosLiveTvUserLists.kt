package com.nuvio.app.livetv.iosapp

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nuvio.app.livetv.model.LiveChannel

/**
 * Favorites, recently watched channels and hidden channels for the iOS Live TV screen: the quick
 * filter views of the Channels tab (helpers below) and the matching Settings sections. Everything
 * is stored per profile by the shared LiveTvPreferences (`userState`: favorites, recent,
 * hiddenChannels); the iOS screen only reads those lists and calls the session wrappers.
 */

/** Which list the Channels tab is showing: every channel, favorites only or recently watched only. */
internal enum class LtvChannelView(val label: String) {
    All("All"),
    Favorites("Favorites"),
    Recent("Recent"),
}

/**
 * Channels without the ones this profile has hidden. The shared channel store keeps hidden
 * channels in its display list (it only applies renames, numbers and logos), so the screen filters
 * them out itself, the same way the Android screen does.
 */
internal fun ltvVisibleChannels(channels: List<LiveChannel>, hiddenKeys: Set<String>): List<LiveChannel> =
    if (hiddenKeys.isEmpty()) channels else channels.filter { it.key !in hiddenKeys }

/** Favorite channels in saved favorite order, skipping keys that match no channel (hidden or removed). */
internal fun ltvFavoriteChannels(channels: List<LiveChannel>, favorites: List<String>): List<LiveChannel> {
    if (channels.isEmpty() || favorites.isEmpty()) return emptyList()
    val byKey = channels.associateBy { it.key }
    val seen = HashSet<String>()
    return favorites.mapNotNull { key -> if (seen.add(key)) byKey[key] else null }
}

/** Recently watched channels, newest first, skipping keys that match no channel (hidden or removed). */
internal fun ltvRecentChannels(channels: List<LiveChannel>, recent: List<String>): List<LiveChannel> {
    if (channels.isEmpty() || recent.isEmpty()) return emptyList()
    val byKey = channels.associateBy { it.key }
    val seen = HashSet<String>()
    return recent.mapNotNull { key -> if (seen.add(key)) byKey[key] else null }
}

/** All channels of the selected view in display order, before the group chip and search filters. */
internal fun ltvChannelsInView(
    view: LtvChannelView,
    visibleChannels: List<LiveChannel>,
    favorites: List<String>,
    recent: List<String>,
): List<LiveChannel> = when (view) {
    LtvChannelView.All -> visibleChannels
    LtvChannelView.Favorites -> ltvFavoriteChannels(visibleChannels, favorites)
    LtvChannelView.Recent -> ltvRecentChannels(visibleChannels, recent)
}

/** Applies the group chip and the search text to [channels]. */
internal fun ltvFilterChannels(
    channels: List<LiveChannel>,
    query: String,
    group: String?,
): List<LiveChannel> {
    if (channels.isEmpty()) return channels
    val q = query.trim().lowercase()
    if (group == null && q.isEmpty()) return channels
    return channels.filter { channel ->
        (group == null || channel.group.ifBlank { "Other" } == group) &&
            (q.isEmpty() || channel.name.lowercase().contains(q))
    }
}

/** How many of [keys] match a channel in [channels] (shown as the Favorites and Recent chip counts). */
internal fun ltvCountMatchingKeys(channels: List<LiveChannel>, keys: List<String>): Int {
    if (channels.isEmpty() || keys.isEmpty()) return 0
    val present = channels.mapTo(HashSet()) { it.key }
    return keys.distinct().count { it in present }
}

/**
 * Name shown for a hidden channel that is no longer in the channel list. Channel keys look like
 * "playlistId|tvgId|name" (possibly with a "#2" suffix for duplicates), so the name can be
 * recovered from the key even when the playlist (or channel) is gone.
 */
internal fun ltvHiddenChannelFallbackName(key: String): String {
    val parts = key.split('|', limit = 3)
    val raw = parts.getOrNull(2)?.takeIf { it.isNotBlank() } ?: key
    val hash = raw.lastIndexOf('#')
    val base = if (hash > 0 && raw.substring(hash + 1).toIntOrNull() != null) raw.substring(0, hash) else raw
    return base.trim().ifBlank { raw.trim() }.ifBlank { "Hidden channel" }
}

/**
 * Hidden channel keys paired with the name to show for them: the channel's current display name
 * (renames included) when the key is still in [channels] — the channel store keeps hidden
 * channels, so this resolves almost every key — otherwise the name recovered from the key.
 * Sorted A–Z for the Settings list.
 */
internal fun ltvHiddenChannelEntries(
    hiddenKeys: Set<String>,
    channels: List<LiveChannel>,
): List<Pair<String, String>> {
    if (hiddenKeys.isEmpty()) return emptyList()
    val byKey = channels.associateBy { it.key }
    return hiddenKeys.map { key ->
        val name = byKey[key]?.name?.takeIf { it.isNotBlank() } ?: ltvHiddenChannelFallbackName(key)
        key to name
    }.sortedWith(compareBy({ it.second.lowercase() }, { it.first }))
}

// ---- Settings sections -------------------------------------------------------

/** A settings row with a title, optional description and a pill button on the right. */
@Composable
internal fun LtvActionRow(
    title: String,
    actionText: String,
    onAction: () -> Unit,
    description: String? = null,
    enabled: Boolean = true,
    actionIcon: ImageVector? = null,
) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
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
                    color = LiveTvIosColors.textSecondary,
                    fontSize = 11.sp,
                    lineHeight = 15.sp,
                )
            }
        }
        LtvPillButton(text = actionText, onClick = onAction, icon = actionIcon, enabled = enabled)
    }
}

/** Settings → Favorites & recent: counts and "Clear recent". */
@Composable
internal fun LtvRecentlyWatchedSettingsSection(
    favoriteCount: Int,
    recentCount: Int,
    onClearRecent: () -> Unit,
    modifier: Modifier = Modifier,
) {
    LtvSettingsSection(title = "Favorites & recent", modifier = modifier) {
        LtvInfoRow(title = "Favorite channels", value = favoriteCount.toString())
        LtvDivider()
        LtvInfoRow(title = "Recently watched", value = recentCount.toString())
        LtvDivider()
        LtvActionRow(
            title = "Clear recent",
            description = if (recentCount > 0) {
                "Forget the channels in the Recent view."
            } else {
                "Nothing watched recently yet."
            },
            actionText = "Clear",
            onAction = onClearRecent,
            enabled = recentCount > 0,
        )
    }
}

/** Settings → Hidden channels: every hidden channel with a "Show" button, plus "Show all". */
@Composable
internal fun LtvHiddenChannelsSettingsSection(
    hiddenKeys: Set<String>,
    channels: List<LiveChannel>,
    onShowChannel: (String) -> Unit,
    onShowAll: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val entries = remember(hiddenKeys, channels) { ltvHiddenChannelEntries(hiddenKeys, channels) }
    LtvSettingsSection(title = "Hidden channels", modifier = modifier) {
        if (entries.isEmpty()) {
            LtvInfoRow(
                title = "No hidden channels",
                value = "None",
                description = "Use the \u22EE button on a channel in the Channels tab to hide it. It can be shown again here.",
            )
        } else {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        text = "${entries.size} hidden channel${if (entries.size == 1) "" else "s"}",
                        color = LiveTvIosColors.text,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium,
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = "Hidden channels are left out of the Channels and Guide lists.",
                        color = LiveTvIosColors.textSecondary,
                        fontSize = 11.sp,
                        lineHeight = 15.sp,
                    )
                }
                LtvPillButton(text = "Show all", onClick = onShowAll, icon = Icons.Default.Visibility)
            }
            LtvDivider()
            entries.forEachIndexed { index, entry ->
                if (index > 0) LtvDivider()
                LtvHiddenChannelRow(label = entry.second, onShow = { onShowChannel(entry.first) })
            }
        }
    }
}

@Composable
private fun LtvHiddenChannelRow(
    label: String,
    onShow: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            text = label,
            color = LiveTvIosColors.text,
            fontSize = 14.sp,
            lineHeight = 18.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        LtvPillButton(text = "Show", onClick = onShow, icon = Icons.Default.Visibility)
    }
}
