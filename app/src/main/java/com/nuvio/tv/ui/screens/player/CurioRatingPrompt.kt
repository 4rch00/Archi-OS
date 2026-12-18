package com.nuvio.tv.ui.screens.player

import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuvio.tv.core.curio.CurioKind
import com.nuvio.tv.core.curio.CurioPromptGate
import com.nuvio.tv.core.curio.CurioStoreEntryPoint
import dagger.hilt.android.EntryPointAccessors
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Carries "a film or a season just finished" from the player to the card that asks how it was.
 *
 * The card is drawn by [CurioRatingPromptHost] at the root of the app, not inside the player, because a
 * finished film leaves the player at once. It is a nudge that expires: a request older than
 * [REQUEST_LIFETIME_MS] is ignored, so an old one never shows on the next screen.
 */
object CurioRatingPromptBus {
    data class Request(
        val title: String,
        val reactionKey: String,
        val promptKey: String,
        val atMs: Long = System.currentTimeMillis(),
    )

    private val _request = MutableStateFlow<Request?>(null)
    val request: StateFlow<Request?> = _request.asStateFlow()

    fun request(request: Request) {
        _request.value = request
    }

    fun consume() {
        _request.value = null
    }

    const val REQUEST_LIFETIME_MS = 15_000L
}

/**
 * Asks Curio's "How was it?" at the end of playback, when it is worth asking.
 *
 * It asks rarely: a film at the end, or the last episode of a season or show after three or more episodes,
 * never during Live TV or with the party panel open, never when the setting is off, and never twice for the
 * same film or season. [CurioPromptGate] and the store decide; this only gathers the facts.
 */
internal fun PlayerRuntimeController.requestCurioRatingPrompt() {
    val id = contentId?.takeIf { it.isNotBlank() } ?: return
    val isMovie = contentType.equals("movie", ignoreCase = true)
    val isSeries = contentType.equals("series", ignoreCase = true)
    // Live TV, channels, cloud files and the like are never asked about.
    if (!isMovie && !isSeries) return
    val season = currentSeason
    val showName = title
    scope.launch {
        val store = EntryPointAccessors.fromApplication(context.applicationContext, CurioStoreEntryPoint::class.java).curioStore()
        if (!store.askAfterWatching.value) return@launch
        val kind = if (isMovie) CurioKind.Movie else CurioKind.Series
        val episodes = if (isMovie) 0 else runCatching {
            watchProgressRepository.getWatchedShowEpisodes()[id]?.size ?: 0
        }.getOrDefault(0)
        val ask = CurioPromptGate.shouldAsk(
            isMovie = isMovie,
            hasNextEpisode = nextEpisodeVideo != null,
            episodesWatched = episodes,
            reachedEnd = true,
            suppressedByPlayer = _uiState.value.showPartyPanel,
        )
        if (!ask) return@launch
        val promptKey = CurioPromptGate.promptKey(kind, id, season)
        val reactionKey = CurioPromptGate.reactionKey(kind, id)
        if (!store.isPromptDue(store.state.value, promptKey, reactionKey)) return@launch
        CurioRatingPromptBus.request(CurioRatingPromptBus.Request(showName, reactionKey, promptKey))
    }
}

/** Outlives the card, so an answer is saved even though the card is gone the moment it is given. */
private val promptScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

/**
 * Shows the "How was it?" card in the corner for ten seconds, then closes it. An answer is saved as a rating
 * and counts as having asked, so the card never comes back for the same title. Place it once, over the whole app.
 */
@Composable
fun BoxScope.CurioRatingPromptHost() {
    val request by CurioRatingPromptBus.request.collectAsStateWithLifecycle()
    val current = request ?: return
    if (System.currentTimeMillis() - current.atMs > CurioRatingPromptBus.REQUEST_LIFETIME_MS) {
        LaunchedEffect(current) { CurioRatingPromptBus.consume() }
        return
    }
    val context = LocalContext.current
    LaunchedEffect(current) {
        delay(CARD_SECONDS * 1_000L)
        // Closing on its own still counts as asking, so a title that was ignored is not asked about again.
        EntryPointAccessors.fromApplication(context.applicationContext, CurioStoreEntryPoint::class.java)
            .curioStore().markPrompted(current.promptKey)
        CurioRatingPromptBus.consume()
    }

    CurioRatingCard(
        title = current.title,
        onReaction = { reaction ->
            // An app-level scope: the card leaves the screen at once, and a scope tied to it would cancel the write.
            promptScope.launch {
                EntryPointAccessors.fromApplication(context.applicationContext, CurioStoreEntryPoint::class.java)
                    .curioStore().react(current.reactionKey, reaction, promptKey = current.promptKey)
            }
            CurioRatingPromptBus.consume()
        },
        onDismiss = {
            promptScope.launch {
                EntryPointAccessors.fromApplication(context.applicationContext, CurioStoreEntryPoint::class.java)
                    .curioStore().markPrompted(current.promptKey)
            }
            CurioRatingPromptBus.consume()
        },
        modifier = Modifier
            .align(Alignment.BottomEnd)
            .padding(end = 48.dp, bottom = 48.dp)
            .zIndex(10f),
    )
}

private const val CARD_SECONDS = 10

