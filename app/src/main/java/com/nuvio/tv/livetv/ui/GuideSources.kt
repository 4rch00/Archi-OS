package com.nuvio.tv.livetv.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuvio.tv.R
import com.nuvio.tv.livetv.data.LiveTvRepository
import com.nuvio.tv.livetv.model.LiveChannel
import com.nuvio.tv.livetv.record.LiveTvNotice
import com.nuvio.tv.livetv.sports.SportsRepository.GameChannels
import com.nuvio.tv.livetv.sports.SportsAddonSource
import com.nuvio.tv.livetv.sports.SportsEntryPoint
import dagger.hilt.android.EntryPointAccessors

/**
 * When a channel hangs: where else the same is on, without leaving the guide. The station's other
 * copies, the other channels with the same game, and failing that those with the same programme.
 */
@Composable
internal fun GuideSources(
    viewModel: LiveTvViewModel,
    channel: LiveChannel,
    playingKey: String?,
    onPick: (LiveChannel) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val copies = remember(channel.key) { viewModel.backupsFor(channel) }
    val sports = remember {
        runCatching { EntryPointAccessors.fromApplication(context.applicationContext, SportsEntryPoint::class.java).sportsRepository() }.getOrNull()
    }
    val found = remember(channel.key) { sources(viewModel, sports, channel, copies) }
    val none = copies.isEmpty() && found.channels.isEmpty()
    LaunchedEffect(none) {
        if (none) {
            LiveTvNotice.show(context.getString(R.string.channel_menu_no_sources))
            onClose()
        }
    }
    if (none) return
    LiveTvBackupFlyout(
        viewModel = viewModel,
        channels = copies,
        gameTitle = found.title,
        gameChannels = found.channels,
        gameGuide = { ch, onNow -> found.game?.guideFor(ch, onNow, System.currentTimeMillis(), settings.use24HourClock) },
        playingKey = playingKey,
        modifier = modifier,
        onPick = onPick,
        onClose = onClose
    )
}

private class Found(val title: String, val channels: List<LiveChannel>, val game: GameChannels? = null)

private fun sources(viewModel: LiveTvViewModel, sports: com.nuvio.tv.livetv.sports.SportsRepository?, channel: LiveChannel, copies: List<LiveChannel>): Found {
    val known = copies.mapTo(HashSet()) { it.key }
    // The channel it was opened on is the way back, also when it has no copies of its own.
    val back = if (copies.isEmpty()) listOf(channel) else emptyList()
    val game = runCatching { sports?.gameChannelsFor(channel.key, exclude = known) }.getOrNull()
    val ofGame = game?.channels.orEmpty().filter { it.key != channel.key && it.sourceId != SportsAddonSource.SOURCE_ID && viewModel.canOfferAsBackup(it) }
    if (game != null && ofGame.isNotEmpty()) return Found(game.title, back + ofGame, game)
    val title = viewModel.currentProgram(channel.key)?.title?.trim().orEmpty()
    if (title.length < 6 || LiveTvRepository.isPlaceholderTitle(title)) return Found("", emptyList())
    val same = viewModel.programs.value.keys.asSequence()
        .filter { it != channel.key && it !in known && viewModel.currentProgram(it)?.title?.trim().equals(title, ignoreCase = true) }
        .mapNotNull(viewModel::channelByKey).filter(viewModel::canOfferAsBackup).take(20).toList()
    return if (same.isEmpty()) Found("", emptyList()) else Found(title, back + same)
}
