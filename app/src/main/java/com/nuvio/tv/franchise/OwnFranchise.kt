package com.nuvio.tv.franchise

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Text
import com.nuvio.tv.core.i18n.tr
import com.nuvio.tv.core.network.NetworkResult
import com.nuvio.tv.core.poster.CustomPosterScreen
import com.nuvio.tv.domain.model.MetaPreview
import com.nuvio.tv.domain.model.enabledAddons
import com.nuvio.tv.domain.repository.AddonRepository
import com.nuvio.tv.domain.repository.CatalogRepository
import com.nuvio.tv.ui.components.NuvioDialog
import com.nuvio.tv.ui.screens.search.FilterWord
import com.nuvio.tv.ui.screens.search.bestFirst
import com.nuvio.tv.ui.screens.search.startYear
import com.nuvio.tv.ui.theme.NuvioTheme
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import javax.inject.Inject
import javax.inject.Singleton

/** Finds the films and series of a franchise in the catalogs the viewer has. */
@Singleton
class FranchiseFinder @Inject constructor(
    private val addons: AddonRepository,
    private val catalogs: CatalogRepository
) {
    private val http by lazy {
        com.nuvio.tv.livetv.data.ForkHttp.builder().callTimeout(25, java.util.concurrent.TimeUnit.SECONDS).build()
    }
    private val facts = FranchiseFacts { url, body ->
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            runCatching {
                val request = okhttp3.Request.Builder().url(url).header(tr("Accept"), "application/json").header("User-Agent", AGENT)
                    .apply { if (body != null) post(body.toRequestBody("application/json".toMediaType())) }.build()
                http.newCall(request).execute().use { r -> if (r.isSuccessful) r.body.string() else null }
            }.getOrNull()
        }
    }

    /** [sure]: everything in it is known to belong to the franchise, in the order of its story. */
    internal data class Answer(val titles: List<FranchiseFind>, val sure: Boolean)

    /** What belongs to the franchise called [name]. Names that only look alike are offered, never chosen. */
    internal suspend fun find(name: String): Answer {
        facts.find(name, java.util.Locale.getDefault().language)?.takeIf { it.isNotEmpty() }?.let { return Answer(it, sure = true) }
        val wanted = " " + FranchiseFacts.plain(name) + " "
        val alike = ask(name).filter { imdb.matches(it.id) && it.startYear() != null && wanted in " " + FranchiseFacts.plain(it.name) + " " }
            .distinctBy { it.id }.bestFirst(name).take(40).sortedBy { it.startYear() }
        return Answer(alike.map { FranchiseFind(it.id, it.apiType.equals("movie", true), it.name, it.startYear() ?: 0) }, sure = false)
    }

    /** Without TMDB: most add-ons also know who plays in a film. */
    suspend fun person(name: String): com.nuvio.tv.domain.model.PersonDetail? {
        val found = ask(name).distinctBy { it.id }
        if (found.isEmpty()) return null
        return com.nuvio.tv.domain.model.PersonDetail(
            tmdbId = 0, name = name, biography = null, birthday = null, deathday = null, placeOfBirth = null, profilePhoto = null, knownFor = null,
            movieCredits = found.filter { it.apiType.equals("movie", true) }, tvCredits = found.filter { it.apiType.equals("series", true) }
        )
    }

    private suspend fun ask(words: String): List<MetaPreview> = coroutineScope {
        val sources = addons.getInstalledAddons().first().enabledAddons().flatMap { addon ->
            addon.catalogs.filter { c ->
                c.apiType.lowercase() in kinds && c.extra.any { it.name.equals("search", true) } &&
                    c.extra.none { it.isRequired && !it.name.equals("search", true) }
            }.map { addon to it }
        }
        sources.map { (addon, catalog) ->
            async {
                withTimeoutOrNull(10_000) {
                    catalogs.getCatalog(
                        addonBaseUrl = addon.baseUrl, addonId = addon.id, addonName = addon.displayName,
                        catalogId = catalog.id, catalogName = catalog.name, type = catalog.apiType,
                        extraArgs = mapOf("search" to words), posterScreen = CustomPosterScreen.SEARCH
                    ).first { it !is NetworkResult.Loading }
                }.let { (it as? NetworkResult.Success)?.data?.items.orEmpty() }
            }
        }.awaitAll().flatten()
    }

    private companion object {
        val kinds = setOf("movie", "series", "anime")
        /** Only these ids fit into a road map. */
        val imdb = Regex("tt\\d{7,10}")
        const val AGENT = "ArchiOS (https://github.com/4rch00/Archi-OS)"
    }
}

private val colours = listOf("#4f9d6b", "#e0a030", "#4a86d8", "#b04fc4", "#d85a4a", "#2fa6a0", "#8c7ae6", "#c9a227")

/** A pack like the ones from the internet, so everything the road maps can do works for it too. [titles] are in the order to watch them in. */
internal fun ownFranchise(name: String, titles: List<FranchiseFind>, now: Long): String {
    val nodes = JSONArray()
    val keys = JSONArray()
    val made = JSONArray()
    fun key(t: FranchiseFind) = t.id.lowercase().replace(':', '-')
    val all = titles.distinctBy { it.id }
    all.forEach { t ->
        keys.put(key(t))
        nodes.put(JSONObject().put("key", key(t)).put("type", if (t.movie) "movie" else "tv").put("title", t.title.take(200)).put("year", t.year).put("imdb", t.imdb)
            .apply { if (t.seasons.isNotEmpty()) put("seasons", JSONArray(t.seasons)) })
    }
    all.sortedBy { it.year }.forEach { made.put(key(it)) }
    val colour = colours[Math.floorMod(name.hashCode(), colours.size)]
    return JSONObject().put("id", "own-$now").put("name", name.take(200)).put("category", FranchisePackParser.OWN)
        .put("theme", JSONObject().put("accent", colour).put("emblem", "clapperboard")).put("nodes", nodes)
        .put("routes", JSONObject().put("story", JSONObject().put("name", tr("Story order")).put("keys", keys)).put("release", JSONObject().put("name", tr("Release order")).put("keys", made))).toString()
}

/** A name is enough: what belongs to it is found, in the right order. Taking out and moving is up to the viewer. */
@Composable
internal fun OwnFranchiseDialog(finder: FranchiseFinder, onSave: (String) -> Unit, onDismiss: () -> Unit, start: String = "") {
    var name by remember { mutableStateOf(start) }
    var found by remember { mutableStateOf<List<FranchiseFind>?>(null) }
    var sure by remember { mutableStateOf(true) }
    var left by remember { mutableStateOf(emptySet<String>()) }
    val field = remember { FocusRequester() }
    val save = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(Unit) { runCatching { field.requestFocus() } }
    LaunchedEffect(name) {
        found = null
        left = emptySet()
        if (name.trim().length < 2) return@LaunchedEffect
        delay(900)
        val answer = finder.find(name.trim())
        sure = answer.sure
        // Found only by its name: nothing is chosen until the viewer does it.
        left = if (answer.sure) emptySet() else answer.titles.map { it.id }.toSet()
        found = answer.titles
    }
    val chosen = found.orEmpty().filter { it.id !in left }
    NuvioDialog(
        onDismiss = onDismiss, title = tr("Own franchise"),
        subtitle = tr("Type its name, for example Naruto or Saw. Then take out what doesn't belong to it."),
        width = 680.dp, usePlatformDefaultWidth = false
    ) {
        OutlinedTextField(
            value = name,
            onValueChange = { name = it },
            singleLine = true,
            modifier = Modifier.fillMaxWidth().focusRequester(field),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = {
                keyboard?.hide()
                runCatching { save.requestFocus() }
            }),
            colors = OutlinedTextFieldDefaults.colors(
                focusedTextColor = NuvioTheme.colors.TextPrimary, unfocusedTextColor = NuvioTheme.colors.TextPrimary,
                cursorColor = NuvioTheme.colors.TextPrimary, focusedBorderColor = NuvioTheme.colors.FocusRing,
                unfocusedBorderColor = NuvioTheme.colors.Border
            )
        )
        val list = found
        when {
            name.trim().length < 2 -> Unit
            list == null -> Text(tr("Searching…"), color = NuvioTheme.colors.TextSecondary)
            list.isEmpty() -> Text(tr("Nothing found under this name."), color = NuvioTheme.colors.TextSecondary)
            else -> {
                Text(
                    tr(if (sure) tr("These belong to it, in the order of the story. OK takes one out, the arrows move it.") else tr("Nobody keeps a list of this one. These only have a similar name: choose what belongs to it.")),
                    color = NuvioTheme.colors.TextSecondary, style = androidx.tv.material3.MaterialTheme.typography.bodySmall
                )
                LazyColumn(Modifier.fillMaxWidth().height(230.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(list, key = { it.id }) { t ->
                        val at = list.indexOf(t)
                        fun move(by: Int) { if (at + by in list.indices) found = list.toMutableList().apply { add(at + by, removeAt(at)) } }
                        val kind = if (t.movie) tr("Film") else if (t.seasons.isNotEmpty()) tr("Season {0}", t.seasons.joinToString()) else tr("Series")
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            FilterWord(
                                text = (if (t.id in left) "○  " else "✓  ") + "${t.title} (${t.year}) · $kind", chosen = t.id !in left,
                                onClick = { left = if (t.id in left) left - t.id else left + t.id }, modifier = Modifier.weight(1f)
                            )
                            FilterWord("▲", chosen = false, onClick = { move(-1) })
                            FilterWord("▼", chosen = false, onClick = { move(1) })
                        }
                    }
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.sm)) {
            FilterWord(
                tr("Save"), chosen = chosen.isNotEmpty(), modifier = Modifier.focusRequester(save),
                onClick = { if (chosen.isNotEmpty()) onSave(ownFranchise(name.trim(), chosen, System.currentTimeMillis())) }
            )
            FilterWord(tr("Cancel"), chosen = false, onClick = onDismiss)
        }
    }
}

/** Where each franchise stands on Home. OK takes one in hand, up and down move it, OK puts it down. */
@Composable
internal fun FranchiseOrderDialog(packs: List<FranchisePack>, order: List<String>, onSort: (List<String>) -> Unit, onDismiss: () -> Unit) {
    var list by remember { mutableStateOf(FranchiseOrder.sorted(packs, order) { it.id }) }
    var held by remember { mutableStateOf<String?>(null) }
    val state = rememberLazyListState()
    val first = remember { FocusRequester() }
    val changed = list.map { it.id } != FranchiseOrder.sorted(packs, order) { it.id }.map { it.id }
    LaunchedEffect(Unit) { runCatching { first.requestFocus() } }
    fun move(from: Int, to: Int) { if (from in list.indices && to in list.indices) list = list.toMutableList().apply { add(to, removeAt(from)) } }
    // The one in hand stays in sight.
    LaunchedEffect(list, held) {
        val at = list.indexOfFirst { it.id == held }
        if (at >= 0 && state.layoutInfo.visibleItemsInfo.drop(1).dropLast(1).none { it.index == at }) state.animateScrollToItem((at - 2).coerceAtLeast(0))
    }
    NuvioDialog(
        onDismiss = { if (held != null) held = null else onDismiss() }, title = tr("Order"),
        subtitle = if (held == null) tr("OK takes one in hand, then up and down move it.") else tr("Up and down move it, left puts it first. OK puts it down."),
        width = 620.dp, usePlatformDefaultWidth = false
    ) {
        LazyColumn(
            Modifier.fillMaxWidth().height(300.dp).onPreviewKeyEvent { e ->
                val at = list.indexOfFirst { it.id == held }
                if (at < 0 || e.key !in arrows) return@onPreviewKeyEvent false
                if (e.type == KeyEventType.KeyDown) when (e.key) {
                    Key.DirectionUp -> move(at, at - 1)
                    Key.DirectionDown -> move(at, at + 1)
                    Key.DirectionLeft -> move(at, 0)
                }
                true
            },
            state, verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            itemsIndexed(list, key = { _, p -> p.id }) { at, p ->
                FilterWord(
                    text = (if (p.id == held) "↕  " else "") + "${at + 1}.  ${p.name}", chosen = p.id == held,
                    onClick = { held = if (held == p.id) null else p.id },
                    modifier = (if (at == 0 && held == null) Modifier.focusRequester(first) else Modifier).fillMaxWidth()
                )
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.sm)) {
            FilterWord(tr("Save"), chosen = changed, onClick = { if (changed) onSort(list.map { it.id }); onDismiss() })
            if (order.isNotEmpty()) FilterWord(tr("Sort on its own"), chosen = false, onClick = { onSort(emptyList()); onDismiss() })
            FilterWord(tr("Cancel"), chosen = false, onClick = onDismiss)
        }
    }
}

private val arrows = setOf(Key.DirectionUp, Key.DirectionDown, Key.DirectionLeft, Key.DirectionRight)

@Composable
internal fun OwnFranchiseOptions(pack: FranchisePack, shown: Boolean, onToggle: () -> Unit, onAgain: () -> Unit, onDelete: () -> Unit, onDismiss: () -> Unit) {
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { first.requestFocus() } }
    NuvioDialog(onDismiss = onDismiss, title = pack.name) {
        Row(horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.sm)) {
            FilterWord(if (shown) tr("Hide") else tr("Show"), chosen = true, onClick = onToggle, modifier = Modifier.focusRequester(first))
            FilterWord(tr("Look it up again"), chosen = false, onClick = onAgain)
            FilterWord(tr("Delete"), chosen = false, onClick = onDelete)
        }
    }
}
