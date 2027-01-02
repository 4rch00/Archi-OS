package com.nuvio.app.features.home.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nuvio.app.core.ui.NuvioAsyncImage as AsyncImage
import com.nuvio.app.features.addons.httpGetText
import com.nuvio.app.features.home.StreamingService
import com.nuvio.app.features.home.StreamingServices
import com.nuvio.app.features.tmdb.TmdbSettingsRepository
import com.nuvio.app.features.tmdb.buildTmdbUrl
import com.nuvio.app.features.collection.Collection
import com.nuvio.app.features.collection.CollectionFolder
import com.nuvio.app.features.collection.CollectionSource
import com.nuvio.app.features.collection.TmdbCollectionFilters
import com.nuvio.app.core.i18n.tr
import com.nuvio.app.features.watchprogress.CurrentDateProvider
import com.nuvio.app.features.seerr.SeerrStorage
import kotlin.time.Clock
import kotlinx.coroutines.launch

@Composable
internal fun LoadStreamingServices() {
    val key = TmdbSettingsRepository.effectiveApiKey()
    LaunchedEffect(key) {
        if (key.isBlank()) return@LaunchedEffect
        StreamingServices.load(Clock.System.now().epochSeconds / 86_400) { path, query -> runCatching { httpGetText(buildTmdbUrl(path, key, query)) }.getOrNull() }
        HomeStreamingChoice.fetch()
    }
}

/** The services under the big picture. Without a TMDB key nobody knows what they have, so there is no bar then. */
@Composable
internal fun StreamingBar(padding: Dp, onOpen: (Int) -> Unit, modifier: Modifier = Modifier) {
    if (!StreamingServices.on || TmdbSettingsRepository.effectiveApiKey().isBlank()) return
    LoadStreamingServices()
    val services = StreamingServices.chosen
    if (services.isEmpty()) return
    val tray = RoundedCornerShape(18.dp)
    BoxWithConstraints(modifier.fillMaxWidth()) {
        if (maxWidth < 760.dp) LazyRow(contentPadding = PaddingValues(horizontal = padding), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(services, key = { it.id }) { Tile(it, Modifier.width(118.dp).height(56.dp)) { onOpen(it.id) } }
        } else Row(
            Modifier.padding(start = padding, end = 16.dp).fillMaxWidth().height(86.dp).clip(tray).background(Color.White.copy(alpha = .05f)).border(1.dp, Color.White.copy(alpha = .1f), tray).padding(7.dp),
            horizontalArrangement = Arrangement.spacedBy(7.dp)
        ) { services.forEach { Tile(it, Modifier.weight(1f).fillMaxHeight()) { onOpen(it.id) } } }
    }
}

@Composable
private fun Tile(service: StreamingService, modifier: Modifier, onClick: () -> Unit) {
    val mouse = remember { MutableInteractionSource() }
    val over by mouse.collectIsHoveredAsState()
    val shape = RoundedCornerShape(12.dp)
    var written by remember(service.id) { mutableStateOf(true) }
    val word = StreamingServices.wordOf(service)
    Box(
        modifier.clip(shape).background(Color.White.copy(alpha = if (over) .14f else .07f)).border(1.dp, Color.White.copy(alpha = if (over) .3f else .06f), shape).hoverable(mouse).clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        if (word != null && written) AsyncImage(word, service.name, Modifier.fillMaxSize().padding(horizontal = 18.dp, vertical = 17.dp), contentScale = ContentScale.Fit, onError = { written = false })
        // Whoever has no lettering at TMDB gets one from us: all of them in one colour, never a coloured sign in between.
        else Text(
            service.name, Modifier.padding(horizontal = 10.dp), color = Color(0xFFF0F0F0), fontWeight = FontWeight.Bold, maxLines = 2, textAlign = TextAlign.Center, overflow = TextOverflow.Ellipsis,
            fontSize = StreamingServices.letters(service.name).sp, lineHeight = (StreamingServices.letters(service.name) + 2).sp
        )
    }
}

/** The films and series of one service as a folder, so they open like any other collection; a tab for every way to sort them. */
internal fun streamingCollection(): Collection {
    val today = CurrentDateProvider.todayIsoDate()
    return Collection(
        id = StreamingServices.COLLECTION, title = tr("Streaming services"), showAllTab = false,
        folders = StreamingServices.all.map { s ->
            fun source(kind: String, title: String, sort: String, votes: Int? = null) = CollectionSource(
                provider = "tmdb", tmdbSourceType = "DISCOVER", title = title, mediaType = kind, sortBy = sort,
                // Without a single vote it is mostly an empty entry, not something new to see.
                filters = TmdbCollectionFilters(watchRegion = StreamingServices.region, withWatchProviders = "${s.id}", releaseDateLte = today, voteCountGte = votes)
            )
            CollectionFolder(
                id = "${s.id}", title = s.name,
                sources = listOf(
                    source("MOVIE", tr("Trending movies"), "popularity.desc"), source("TV", tr("Trending series"), "popularity.desc"),
                    source("MOVIE", tr("New movies"), "primary_release_date.desc", 3), source("TV", tr("New series"), "first_air_date.desc", 3),
                    source("MOVIE", tr("Most popular movies"), "vote_count.desc"), source("TV", tr("Most popular series"), "vote_count.desc")
                )
            )
        }
    )
}

/** Which services somebody chose, kept for the whole account beside the start page. */
internal object HomeStreamingChoice {
    private const val LIST = "archi_streaming_list"
    private const val PICKED = "archi_services"
    private val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Default)
    private var job: kotlinx.coroutines.Job? = null
    private var asked = false

    fun start(region: String) = StreamingServices.start(region, SeerrStorage.loadShared(LIST), SeerrStorage.loadShared(PICKED), store = { SeerrStorage.saveShared(LIST, it) }) { text ->
        SeerrStorage.saveShared(PICKED, text)
        job?.cancel()
        job = scope.launch {
            kotlinx.coroutines.delay(1_500)
            runCatching { com.nuvio.app.features.home.HomeCatalogSettingsSyncService.saveShared(PICKED, text) }
        }
    }

    suspend fun fetch() {
        if (asked) return
        val there = runCatching { com.nuvio.app.features.home.HomeCatalogSettingsSyncService.loadShared(PICKED) }.getOrNull() ?: return
        asked = true
        if (there.isNotBlank() && job?.isActive != true) { SeerrStorage.saveShared(PICKED, there); StreamingServices.take(there) }
    }
}
