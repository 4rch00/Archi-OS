package com.nuvio.tv.livetv.ui

import com.nuvio.tv.livetv.model.ChannelSort
import com.nuvio.tv.livetv.model.LiveChannel
import com.nuvio.tv.livetv.model.LiveTvSettings
import com.nuvio.tv.livetv.model.LiveUserState
import com.nuvio.tv.livetv.parental.ParentalControls
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged

/** Shared guide/picker policy, including the guide's separate pool for custom-group copies. */
internal data class LiveTvChannelVisibility(
    val notHidden: List<LiveChannel>,
    val shown: List<LiveChannel>,
    val lockedIds: Set<String>,
    val visible: List<LiveChannel>,
)

internal fun liveTvChannelVisibility(
    channels: List<LiveChannel>,
    user: LiveUserState,
    settings: LiveTvSettings,
): LiveTvChannelVisibility {
    // A hidden playlist group can still supply custom groups, but never the all-channels picker.
    // A playlist this profile doesn't show supplies nothing at all, custom groups included.
    val kept = if (user.groupTagFilters.isEmpty()) emptySet() else user.keptChannelKeys + user.favorites
    val tagMatcher = user.groupTagFilters.takeIf { it.isNotEmpty() }
        ?.let { com.nuvio.tv.livetv.model.LiveTvGroupTags.Matcher(it) }
    val notHidden = if (user.hiddenChannels.isEmpty() && user.hiddenPlaylists.isEmpty() && tagMatcher == null)
        channels else channels.filterOrSame {
        it.key !in user.hiddenChannels && !user.hidesPlaylistOf(it) &&
            (tagMatcher == null || it.key in kept || !tagMatcher.matches(it.group))
    }
    // Older setups (and the Drive backup) keep plain group names; match those too.
    // Another login of the same provider stays behind the first one, ready to step in.
    val twins = if (settings.autoBackupChannel) com.nuvio.tv.livetv.model.SameProvider.of(notHidden) else null
    val single = if (twins == null) notHidden else notHidden.filterOrSame { !twins.hides(it) || it.key in user.recent }
    val shown = if (user.hiddenGroups.isEmpty()) {
        single
    } else {
        single.filterOrSame {
            it.groupId !in user.hiddenGroups &&
                it.group !in user.hiddenGroups &&
                it.groupId.substringAfter("::") !in user.hiddenGroups
        }
    }
    val lockedIds = HashSet<String>()
    val seenGroups = HashSet<String>()
    notHidden.forEach { channel ->
        if (seenGroups.add(channel.groupId) && ParentalControls.isLocked(channel.groupId, channel.group, settings, user.lockedGroups)) {
            lockedIds += channel.groupId
        }
    }
    user.customGroups.forEach { group ->
        if (ParentalControls.isLocked(group.id, group.name, settings, user.lockedGroups)) lockedIds += group.id
    }
    val visible = if (lockedIds.isEmpty()) shown else shown.filterOrSame { it.groupId !in lockedIds }
    return LiveTvChannelVisibility(notHidden, shown, lockedIds, visible)
}

/** [filter], but the list itself when every item passes (no copy of a huge channel list). */
internal inline fun <T> List<T>.filterOrSame(keep: (T) -> Boolean): List<T> {
    val firstOut = indexOfFirst { !keep(it) }
    if (firstOut < 0) return this
    val out = ArrayList<T>(minOf(size - 1, maxOf(firstOut, 256)))
    for (i in 0 until firstOut) out += this[i]
    for (i in firstOut + 1 until size) this[i].let { if (keep(it)) out += it }
    return out
}

internal fun sortLiveTvChannels(channels: List<LiveChannel>, sort: ChannelSort): List<LiveChannel> = when (sort) {
    ChannelSort.PLAYLIST -> channels
    ChannelSort.NUMBER -> channels.sortedBy { it.number }
    ChannelSort.NAME -> ChannelNameSort.sort(channels)
}

/** Exactly the guide's allVisibleChannels policy without building groups, programs or timers. */
internal fun allowedLiveTvChannels(
    channels: List<LiveChannel>,
    user: LiveUserState,
    settings: LiveTvSettings,
): List<LiveChannel> = sortLiveTvChannels(liveTvChannelVisibility(channels, user, settings).visible, settings.channelSort)

internal fun allowedLiveTvChannelsFlow(
    channels: Flow<List<LiveChannel>>,
    user: Flow<LiveUserState>,
    settings: Flow<LiveTvSettings>,
    unlocked: Flow<Set<String>> = ParentalControls.unlocked,
): Flow<List<LiveChannel>> = combine(
    channels,
    user.distinctUntilChanged { previous, next ->
        previous.hiddenChannels == next.hiddenChannels && previous.hiddenGroups == next.hiddenGroups &&
            previous.hiddenPlaylists == next.hiddenPlaylists && previous.groupTagFilters == next.groupTagFilters &&
            (next.groupTagFilters.isEmpty() || previous.keptChannelKeys == next.keptChannelKeys) &&
            previous.lockedGroups == next.lockedGroups && previous.customGroups == next.customGroups
    },
    settings.distinctUntilChanged { previous, next ->
        previous.channelSort == next.channelSort && previous.parentalPin == next.parentalPin &&
            previous.lockAdultContent == next.lockAdultContent
    },
    unlocked,
) { currentChannels, currentUser, currentSettings, _ ->
    allowedLiveTvChannels(currentChannels, currentUser, currentSettings)
}

// Numbered channels are display copies. Retain just a few pages, even when the
// user enables sequential numbering on a six-figure All Channels list.
internal fun numberedChannels(source: List<LiveChannel>): List<LiveChannel> {
    if (source.size < 1024) return source.mapIndexed { i, c -> c.copy(number = i + 1) }
    return NumberedChannels(source)
}

internal class NumberedChannels(val original: List<LiveChannel>) : AbstractList<LiveChannel>(), java.util.RandomAccess {
    private val source get() = original
    override val size = original.size
    private val pages = object : LinkedHashMap<Int, List<LiveChannel>>(8, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Int, List<LiveChannel>>?) = this.size > 4
    }
    override fun get(index: Int): LiveChannel {
        if (index !in source.indices) throw IndexOutOfBoundsException()
        val start = index and 63.inv()
        val page = synchronized(pages) {
            pages.getOrPut(start) {
                List(minOf(64, source.size - start)) { offset ->
                    val at = start + offset
                    val c = source[at]
                    if (c.number == at + 1) c else c.copy(number = at + 1)
                }
            }
        }
        return page[index - start]
    }
}


internal fun List<LiveChannel>.positionOfKey(key: String?): Int {
    if (key == null) return -1
    return (if (this is NumberedChannels) original else this).indexOfFirst { it.key == key }
}
