package com.nuvio.app.features.home.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.nuvio.app.core.i18n.tr
import com.nuvio.app.features.details.MetaDetails
import com.nuvio.app.features.details.MetaDetailsRepository
import com.nuvio.app.features.details.isReleasedBy
import com.nuvio.app.features.watchprogress.ContinueWatchingItem
import com.nuvio.app.features.watchprogress.CurrentDateProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

/** One after the other and after the rows: the start page comes first. */
private val oneByOne = Semaphore(2)

/** "6 left": the episodes that are out, this one included. Null until it is known, and for films. */
@Composable
internal fun episodesLeftText(item: ContinueWatchingItem): String? {
    val season = item.seasonNumber?.takeIf { it > 0 } ?: return null
    val episode = item.episodeNumber ?: return null
    var left by remember(item.parentMetaId, season, episode) { mutableStateOf<Int?>(null) }
    LaunchedEffect(item.parentMetaId, season, episode) {
        val meta = MetaDetailsRepository.peek(item.parentMetaType, item.parentMetaId) ?: run {
            delay(1_500)
            try {
                oneByOne.withPermit { MetaDetailsRepository.fetch(item.parentMetaType, item.parentMetaId) }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                null
            }
        }
        left = meta?.episodesLeft(season, episode, CurrentDateProvider.todayIsoDate())
    }
    return when (val n = left) {
        null, 0 -> null
        1 -> tr("Last episode")
        else -> tr("{0} episodes left", n)
    }
}

internal fun MetaDetails.episodesLeft(season: Int, episode: Int, today: String): Int =
    videos.filter { v -> (v.season ?: 0) > 0 && v.episode != null && v.isReleasedBy(today) }.map { it.season!! to it.episode!! }.distinct()
        .count { (s, e) -> s > season || (s == season && e >= episode) }
