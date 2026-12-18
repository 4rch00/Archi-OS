package com.nuvio.tv.livetv.series

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.nuvio.tv.R
import com.nuvio.tv.domain.model.Meta
import com.nuvio.tv.domain.model.isSeriesLikeType
import com.nuvio.tv.livetv.data.CustomChannelDef
import com.nuvio.tv.livetv.data.SeriesChannels
import com.nuvio.tv.livetv.data.toCustomEntry
import com.nuvio.tv.livetv.record.LiveTvNotice
import com.nuvio.tv.livetv.ui.AddToChannelDialog
import com.nuvio.tv.livetv.ui.metaMovieEntry
import com.nuvio.tv.livetv.ui.metaSeasonOptions
import dagger.hilt.android.EntryPointAccessors
import kotlinx.coroutines.launch

/**
 * The detail page's series-channel button: whether this series already runs as a 24/7 Live
 * TV channel, and toggling it in or out. Null for anything that is not a series with episodes.
 */
@Composable
fun rememberSeriesChannelButton(meta: Meta): SeriesChannelButton? {
    val isSeries = isSeriesLikeType(meta.apiType)
    val isMovie = meta.apiType.equals("movie", ignoreCase = true)
    if ((!isSeries || meta.watchableEpisodes().isEmpty()) && !isMovie) return null
    val context = LocalContext.current
    val entryPoint = remember {
        runCatching {
            EntryPointAccessors.fromApplication(
                context.applicationContext, SeriesChannelEntryPoint::class.java
            )
        }.getOrNull()
    } ?: return null
    val repo = remember { entryPoint.liveTvRepository() }
    val prefs = remember { entryPoint.liveTvPreferences() }
    val lists by prefs.playlists.collectAsState(initial = emptyList())
    val profileId by prefs.profileChanges.collectAsState(initial = prefs.activeProfileId)
    val customChanges by prefs.customChannelChanges.collectAsState(initial = 0)
    val candidates = remember(meta.id, meta.imdbId) {
        buildSet {
            add(SeriesChannels.canonicalId(meta.id, meta.imdbId))
            add(meta.id)
            meta.imdbId?.takeIf { it.isNotBlank() }?.let { add(it) }
        }
    }
    var customDefs by remember(profileId) { mutableStateOf<List<CustomChannelDef>>(emptyList()) }
    LaunchedEffect(repo, profileId, customChanges) {
        customDefs = runCatching { repo.customChannels() }.getOrDefault(emptyList())
    }
    val on = lists.any { pl ->
        pl.isSeries && (pl.seriesId in candidates || SeriesChannels.entryIds(pl).any { it in candidates })
    } || customDefs.any { def -> def.entries.any { it.parentId in candidates } }
    var dialogVisible by remember(meta.id) { mutableStateOf(false) }
    var pending by remember(meta.id) { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val toggle: () -> Unit = remember(scope, pending, on, repo, candidates, context, meta) {
        {
            if (!pending) {
                pending = true
                scope.launch {
                    try {
                        if (on) {
                            if (repo.removeSeriesChannel(candidates)) {
                                customDefs = runCatching { repo.customChannels() }.getOrDefault(customDefs)
                                LiveTvNotice.show(
                                    context.getString(R.string.series_channel_removed_notice, meta.name)
                                )
                            }
                        } else if (repo.addSeriesChannelFromMeta(meta)) {
                            LiveTvNotice.show(
                                context.getString(R.string.series_channel_added_notice, meta.name)
                            )
                        }
                    } catch (failure: Exception) {
                        LiveTvNotice.show(
                            context.getString(R.string.series_channel_failed_notice, meta.name)
                        )
                    } finally {
                        pending = false
                    }
                }
            }
        }
    }
    if (dialogVisible) {
        val seasons = remember(meta.id, meta.imdbId) { if (isSeries) metaSeasonOptions(meta) else emptyList() }
        val movie = remember(meta.id, meta.imdbId) { metaMovieEntry(meta) }
        AddToChannelDialog(
            title = meta.name,
            seasons = seasons,
            movie = movie,
            existingChannels = customDefs,
            onDismiss = { dialogVisible = false },
            onConfirm = { targetId, newName, shuffle, entries ->
                dialogVisible = false
                if (!pending) {
                    pending = true
                    scope.launch {
                        try {
                            val customEntries = entries.map { it.toCustomEntry() }
                            val ok = if (targetId == null) {
                                repo.createCustomChannel(newName, meta.poster, shuffle, customEntries) != null
                            } else {
                                repo.addEntriesToCustomChannel(targetId, customEntries)
                            }
                            if (ok) {
                                val channelName = newName.takeIf { targetId == null && it.isNotBlank() }
                                    ?: customDefs.firstOrNull { it.id == targetId }?.name
                                    ?: meta.name
                                LiveTvNotice.show(
                                    context.getString(R.string.series_channel_added_notice, channelName)
                                )
                                customDefs = runCatching { repo.customChannels() }.getOrDefault(customDefs)
                            }
                        } catch (failure: Exception) {
                            LiveTvNotice.show(
                                context.getString(R.string.series_channel_failed_notice, meta.name)
                            )
                        } finally {
                            pending = false
                        }
                    }
                }
            },
        )
    }
    return SeriesChannelButton(
        on = on,
        pending = pending,
        toggle = toggle,
        dialogVisible = dialogVisible,
        openDialog = { dialogVisible = true },
        dismissDialog = { dialogVisible = false },
    )
}
