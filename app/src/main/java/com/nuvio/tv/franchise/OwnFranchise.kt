package com.nuvio.tv.franchise

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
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
import com.nuvio.tv.ui.screens.search.titleDistance
import com.nuvio.tv.ui.theme.NuvioTheme
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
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
    /** Everything whose name holds [words], oldest first. */
    suspend fun find(words: String): List<MetaPreview> = ask(words)
        .filter { known.matches(it.id) && it.startYear() != null && titleDistance(it.name, words) <= 4 }
        .bestFirst(words).take(80).sortedBy { it.startYear() }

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
        val known = Regex("tt\\d{7,10}|tmdb:\\d+")
    }
}

private val colours = listOf("#4f9d6b", "#e0a030", "#4a86d8", "#b04fc4", "#d85a4a", "#2fa6a0", "#8c7ae6", "#c9a227")

/** A pack like the ones from the internet, so everything the road maps can do works for it too. */
internal fun ownFranchise(name: String, titles: List<MetaPreview>, now: Long): String {
    val nodes = JSONArray()
    val keys = JSONArray()
    titles.distinctBy { it.id }.sortedBy { it.startYear() }.forEach { t ->
        val key = t.id.lowercase().replace(':', '-')
        keys.put(key)
        nodes.put(JSONObject().put("key", key).put("type", if (t.apiType.equals("movie", true)) "movie" else "tv")
            .put("title", t.name.take(200)).put("year", t.startYear() ?: 0)
            .apply { if (t.id.startsWith("tt")) put("imdb", t.id) else put("tmdb", t.id.substringAfter(':').toInt()) })
    }
    val colour = colours[Math.floorMod(name.hashCode(), colours.size)]
    return JSONObject().put("id", "own-$now").put("name", name.take(200)).put("category", FranchisePackParser.OWN)
        .put("theme", JSONObject().put("accent", colour).put("emblem", "clapperboard")).put("nodes", nodes)
        .put("routes", JSONObject().put("release", JSONObject().put("name", tr("Release order")).put("keys", keys))).toString()
}

/** A name is enough: what belongs to it is found and ticked, the viewer only takes out what doesn't fit. */
@Composable
internal fun OwnFranchiseDialog(finder: FranchiseFinder, onSave: (String) -> Unit, onDismiss: () -> Unit) {
    var name by remember { mutableStateOf("") }
    var found by remember { mutableStateOf<List<MetaPreview>?>(null) }
    var left by remember { mutableStateOf(emptySet<String>()) }
    val field = remember { FocusRequester() }
    val save = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(Unit) { runCatching { field.requestFocus() } }
    LaunchedEffect(name) {
        found = null
        left = emptySet()
        if (name.trim().length < 2) return@LaunchedEffect
        delay(500)
        found = finder.find(name.trim())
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
            else -> LazyColumn(Modifier.fillMaxWidth().height(230.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                items(list, key = { it.apiType + it.id }) { t ->
                    val kind = if (t.apiType.equals("movie", true)) tr("Film") else tr("Series")
                    FilterWord(
                        text = (if (t.id in left) "○  " else "✓  ") + "${t.name} (${t.startYear()}) · $kind",
                        chosen = t.id !in left,
                        onClick = { left = if (t.id in left) left - t.id else left + t.id }
                    )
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

@Composable
internal fun OwnFranchiseOptions(pack: FranchisePack, shown: Boolean, onToggle: () -> Unit, onDelete: () -> Unit, onDismiss: () -> Unit) {
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { first.requestFocus() } }
    NuvioDialog(onDismiss = onDismiss, title = pack.name) {
        Row(horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.sm)) {
            FilterWord(if (shown) tr("Hide") else tr("Show"), chosen = true, onClick = onToggle, modifier = Modifier.focusRequester(first))
            FilterWord(tr("Delete"), chosen = false, onClick = onDelete)
        }
    }
}
