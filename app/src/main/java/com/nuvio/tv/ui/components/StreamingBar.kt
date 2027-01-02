package com.nuvio.tv.ui.components

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.Text
import coil3.compose.AsyncImage
import com.nuvio.tv.core.i18n.tr
import com.nuvio.tv.core.tmdb.TmdbKey
import com.nuvio.tv.domain.model.Collection
import com.nuvio.tv.domain.model.CollectionFolder
import com.nuvio.tv.domain.model.TmdbCollectionFilters
import com.nuvio.tv.domain.model.TmdbCollectionMediaType
import com.nuvio.tv.domain.model.TmdbCollectionSource
import com.nuvio.tv.domain.model.TmdbCollectionSort
import com.nuvio.tv.domain.model.TmdbCollectionSourceType
import com.nuvio.tv.franchise.FranchiseHero
import com.nuvio.tv.franchise.FranchiseHomeFocus
import com.nuvio.tv.ui.screens.settings.SettingsActionRow
import com.nuvio.tv.ui.screens.settings.SettingsMultiChoiceDialog
import com.nuvio.tv.ui.screens.settings.SettingsToggleRow
import com.nuvio.tv.ui.theme.NuvioTheme
import java.util.Locale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Which services somebody chose, kept for the whole account beside the start page. */
internal object HomeStreamingChoice {
    private const val PICKED = "archi_services"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var job: Job? = null
    private var asked = false
    private var app: Context? = null

    private val account get() = app?.let { dagger.hilt.android.EntryPointAccessors.fromApplication(it, AccountEntry::class.java).homeCatalogSync() }

    @dagger.hilt.EntryPoint
    @dagger.hilt.InstallIn(dagger.hilt.components.SingletonComponent::class)
    internal interface AccountEntry { fun homeCatalogSync(): com.nuvio.tv.core.sync.HomeCatalogSettingsSyncService }

    fun start(context: Context) {
        val store = context.applicationContext.getSharedPreferences("streaming_bar", Context.MODE_PRIVATE)
        app = context.applicationContext
        StreamingServices.start(Locale.getDefault().country, store.getString("list", null), store.getString(PICKED, null), store = { store.edit().putString("list", it).apply() }) { text ->
            store.edit().putString(PICKED, text).apply()
            job?.cancel()
            job = scope.launch { delay(1_500); runCatching { account?.saveShared(PICKED, text) } }
        }
    }

    suspend fun fetch() {
        if (asked) return
        val there = runCatching { account?.loadShared(PICKED) }.getOrNull() ?: return
        asked = true
        if (there.isNotBlank() && job?.isActive != true) {
            app?.getSharedPreferences("streaming_bar", Context.MODE_PRIVATE)?.edit()?.putString(PICKED, there)?.apply()
            withContext(Dispatchers.Main) { StreamingServices.take(there) }
        }
    }
}

@Composable
private fun Load() {
    val key = TmdbKey.value
    LaunchedEffect(key) {
        if (key.isBlank()) return@LaunchedEffect
        StreamingServices.load(System.currentTimeMillis() / 86_400_000) { path, query ->
            withContext(Dispatchers.IO) { tmdbText("$path?api_key=$key" + query.entries.joinToString("") { "&${it.key}=${it.value}" }) }
        }
        HomeStreamingChoice.fetch()
    }
}

/** The services above the franchises. Without a TMDB key nobody knows what they have, so there is no bar then. */
@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
internal fun StreamingBar(start: Dp, onFocused: () -> Unit, onOpen: (Int) -> Unit) {
    if (!StreamingServices.on || TmdbKey.value.isBlank()) return
    Load()
    val services = StreamingServices.chosen
    if (services.isEmpty()) return
    val tray = RoundedCornerShape(14.dp)
    Row(
        Modifier.padding(start = start, end = 16.dp, bottom = 18.dp).fillMaxWidth().height(64.dp).clip(tray).background(Color.White.copy(alpha = .05f))
            .border(1.dp, Color.White.copy(alpha = .1f), tray).padding(5.dp).focusGroup(),
        horizontalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        services.forEach { service ->
            var focused by remember(service.id) { mutableStateOf(false) }
            var written by remember(service.id) { mutableStateOf(true) }
            val word = StreamingServices.wordOf(service)
            val shape = RoundedCornerShape(10.dp)
            val line = tr("Films and series of {0}", service.name)
            Box(
                Modifier.weight(1f).fillMaxHeight().onFocusChanged {
                    focused = it.isFocused
                    if (it.isFocused) {
                        onFocused()
                        FranchiseHomeFocus.hero.value = FranchiseHero(service.name, word, "", line, null)
                    }
                }.clip(shape).background(Color.White.copy(alpha = if (focused) .2f else .07f))
                    .then(if (focused) Modifier.border(2.dp, NuvioTheme.focusRing.brush(), shape) else Modifier)
                    .clickable(remember { MutableInteractionSource() }, indication = null) { onOpen(service.id) },
                contentAlignment = Alignment.Center
            ) {
                if (word != null && written) AsyncImage(word, service.name, Modifier.fillMaxSize().padding(horizontal = 12.dp, vertical = 13.dp), contentScale = ContentScale.Fit, onError = { written = false })
                // Whoever has no lettering at TMDB gets one from us: all of them in one colour, never a coloured sign in between.
                else Text(
                    service.name, Modifier.padding(horizontal = 6.dp), color = Color(0xFFF0F0F0), fontSize = (StreamingServices.letters(service.name) * .8f).sp, lineHeight = (StreamingServices.letters(service.name) * .8f + 2).sp,
                    fontWeight = FontWeight.Bold, textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

/** The films and series of one service as a folder, so they open like any other collection; a tab for every way to sort them. */
internal fun streamingCollection(): Collection {
    val today = java.time.LocalDate.now().toString()
    return Collection(
        id = StreamingServices.COLLECTION, title = tr("Streaming services"), showAllTab = false,
        folders = StreamingServices.all.map { s ->
            fun source(kind: TmdbCollectionMediaType, title: String, sort: TmdbCollectionSort, votes: Int? = null) = TmdbCollectionSource(
                TmdbCollectionSourceType.DISCOVER, title, mediaType = kind, sortBy = sort.value,
                // Without a single vote it is mostly an empty entry, not something new to see.
                filters = TmdbCollectionFilters(watchRegion = StreamingServices.region, withWatchProviders = "${s.id}", releaseDateLte = today, voteCountGte = votes)
            )
            CollectionFolder(
                id = "${s.id}", title = s.name,
                sources = listOf(
                    source(TmdbCollectionMediaType.MOVIE, tr("Trending movies"), TmdbCollectionSort.POPULAR_DESC), source(TmdbCollectionMediaType.TV, tr("Trending series"), TmdbCollectionSort.POPULAR_DESC),
                    source(TmdbCollectionMediaType.MOVIE, tr("New movies"), TmdbCollectionSort.RELEASE_DATE_DESC, 3), source(TmdbCollectionMediaType.TV, tr("New series"), TmdbCollectionSort.FIRST_AIR_DATE_DESC, 3),
                    source(TmdbCollectionMediaType.MOVIE, tr("Most popular movies"), TmdbCollectionSort.VOTE_COUNT_DESC), source(TmdbCollectionMediaType.TV, tr("Most popular series"), TmdbCollectionSort.VOTE_COUNT_DESC)
                )
            )
        }
    )
}

/** Whether the bar is there, and who stands in it. */
@Composable
internal fun StreamingServicesRows() {
    val able = TmdbKey.value.isNotBlank()
    var choosing by remember { mutableStateOf(false) }
    SettingsToggleRow(
        title = tr("Streaming services"),
        subtitle = if (able) tr("A bar on the start page. Choose a service to see its films and series. Who has what comes from JustWatch by way of TMDB.") else tr("Needs your own TMDB key: Settings, Services, TMDB."),
        checked = StreamingServices.on && able, onToggle = { if (able) StreamingServices.show(!StreamingServices.on) }
    )
    if (!able || !StreamingServices.on) return
    SettingsActionRow(title = tr("Choose the services"), subtitle = StreamingServices.chosen.joinToString { it.name }.ifEmpty { null }, onClick = { choosing = true })
    Load()
    if (choosing) SettingsMultiChoiceDialog(
        title = tr("Streaming services"), subtitle = tr("Up to {0}. They stand in the order you choose them in.", StreamingServices.MOST),
        options = StreamingServices.all.map { com.nuvio.tv.ui.screens.settings.SettingsPickerOption(it.id, it.name) }, selectedValues = StreamingServices.chosen.map { it.id },
        onValuesSelected = { StreamingServices.pick(it); choosing = false }, onDismiss = { choosing = false }, maxSelections = StreamingServices.MOST
    )
}
