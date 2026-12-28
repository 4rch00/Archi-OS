package com.nuvio.app.livetv.ui

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuvio.app.features.livetv.LiveTvHost
import com.nuvio.app.features.livetv.LiveTvPlayRequest
import com.nuvio.app.livetv.LiveTv
import com.nuvio.app.livetv.model.ChannelGroup
import com.nuvio.app.livetv.model.EpgProgram
import com.nuvio.app.livetv.model.LiveChannel
import com.nuvio.app.livetv.onePerProvider
import com.nuvio.app.livetv.model.LiveTvSettings
import com.nuvio.app.livetv.model.ZapMode
import kotlinx.coroutines.delay

/** Your channels in list order, without the ones you've hidden. */
private fun visibleChannels(live: LiveTv): List<LiveChannel> {
    val user = live.userState.value
    return live.store.displayChannels.value.onePerProvider(com.nuvio.app.livetv.player.LivePlayback.autoBackup, user.hiddenPlaylists, user.favorites + user.recent).filter { it.sourceId !in user.hiddenPlaylists && it.key !in user.hiddenChannels && it.groupId !in user.hiddenGroups && !user.hidesByGroupTag(it, user.keptChannelKeys) }
}

/** What the player needs to open a channel. Also remembers the channel's protection details, if it has any. */
fun liveTvRequest(channel: LiveChannel, programs: List<EpgProgram>?, now: Long): LiveTvPlayRequest {
    com.nuvio.app.livetv.player.LiveTvDrm.remember(channel)
    return LiveTvPlayRequest(
        url = channel.url,
        title = channel.name,
        poster = channel.logo,
        channelKey = channel.key,
        headers = channel.headers,
        subtitle = programs?.firstOrNull { it.isLive(now) }?.displayTitle(),
        addonManifestUrl = channel.addon?.manifestUrl,
        addonId = channel.addon?.let { com.nuvio.app.features.addons.AddonRepository.uiState.value.addons.firstOrNull { addon -> addon.manifestUrl == it.manifestUrl }?.manifest?.id },
        addonChannelId = channel.addon?.channelId,
        addonChannelType = channel.addon?.channelType,
        addonName = channel.addon?.addonName,
        addonLogo = channel.addon?.addonLogo,
    )
}

/**
 * The channel keys the guide (or the in-player channel panel) was showing last. Channel up/down
 * steps through this list first, so watching from Favorites cycles your favorites — as on TV,
 * where zapping follows the browsed group — instead of the channel's own group in the full list.
 */
private object LiveTvZapBrowse {
    @Volatile
    var keys: List<String> = emptyList()

    @Volatile
    var zapMode: ZapMode = ZapMode.GROUP

    @Volatile
    var reverseZap: Boolean = false
}

/** Remembers the list currently on screen as the one channel up/down should step through. */
fun rememberLiveTvZapList(channels: List<LiveChannel>) {
    LiveTvZapBrowse.keys = channels.map { it.key }
}

/** Keeps zap's settings (group/all, reversed) current for the non-Compose zap entry point. */
fun rememberLiveTvZapSettings(settings: LiveTvSettings) {
    LiveTvZapBrowse.zapMode = settings.zapMode
    LiveTvZapBrowse.reverseZap = settings.reverseZap
}

/** The browsed group's channels in their shown order, or null when no group list applies. */
private fun groupZapList(live: LiveTv, currentKey: String): List<LiveChannel>? {
    val user = live.userState.value
    val byKey = live.store.displayChannels.value.associateBy { it.key }
    val ordered = when (val last = user.lastGroupId) {
        ChannelGroup.FAVORITES -> user.favorites.mapNotNull { byKey[it] }
        ChannelGroup.RECENT -> user.recent.mapNotNull { byKey[it] }
        else -> when {
            last == null || last == ChannelGroup.ALL || last == ChannelGroup.SEARCH -> null
            last.startsWith(ChannelGroup.CUSTOM_PREFIX) ->
                user.customGroups.firstOrNull { it.id == last }?.channelKeys?.mapNotNull { byKey[it] }
            else -> visibleChannels(live).filter { it.groupId == last }
        }
    }
    return ordered?.takeIf { it.size > 1 && it.any { c -> c.key == currentKey } }
}

/** The channel [delta] steps from [currentKey], wrapping round the ends. */
fun zapLiveTv(context: Context, currentKey: String, delta: Int) {
    val live = LiveTv.get(context)
    val all = visibleChannels(live)
    if (all.isEmpty()) return
    val allByKey = all.associateBy { it.key }
    val browsed = LiveTvZapBrowse.keys.mapNotNull { allByKey[it] }
    val list = when {
        LiveTvZapBrowse.zapMode == ZapMode.ALL -> all
        browsed.size > 1 && browsed.any { it.key == currentKey } -> browsed
        else -> groupZapList(live, currentKey) ?: all
    }
    val dir = if (LiveTvZapBrowse.reverseZap) -delta else delta
    val at = list.indexOfFirst { it.key == currentKey }
    val next = list[((if (at < 0) 0 else at) + dir).mod(list.size)]
    com.nuvio.app.livetv.player.LiveTvPauseBuffer.dropIfOtherChannel(next.key)
    com.nuvio.app.livetv.player.LiveTvReconnect.arm(next.url, next.key)
    LiveTvHost.openChannel?.invoke(liveTvRequest(next, live.repository.programs.value[next.key], System.currentTimeMillis()))
}

/** What's on now for a channel, kept up to date while the player is open. */
@Composable
fun liveTvNowPlaying(channelKey: String): String? {
    val context = LocalContext.current.applicationContext
    val live = remember { LiveTv.get(context) }
    val programs by live.repository.programs.collectAsStateWithLifecycle()
    var now by remember { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(30_000)
            now = System.currentTimeMillis()
        }
    }
    return programs[channelKey]?.firstOrNull { it.isLive(now) }?.displayTitle()
}
