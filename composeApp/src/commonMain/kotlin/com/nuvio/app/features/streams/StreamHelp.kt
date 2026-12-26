package com.nuvio.app.features.streams

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.nuvio.app.core.ui.nuvio
import com.nuvio.app.features.addons.AddonRepository
import com.nuvio.app.features.addons.enabledAddons
import com.nuvio.app.features.home.MetaPreview
import com.nuvio.app.features.home.components.HomePosterCard
import com.nuvio.app.features.home.stableKey
import com.nuvio.app.features.search.SearchRepository
import com.nuvio.app.features.search.sameTitleElsewhere
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.action_retry
import nuvio.composeapp.generated.resources.stream_help_answered
import nuvio.composeapp.generated.resources.stream_help_failed
import nuvio.composeapp.generated.resources.stream_help_not_meant
import nuvio.composeapp.generated.resources.stream_help_searching
import nuvio.composeapp.generated.resources.stream_help_twins
import nuvio.composeapp.generated.resources.stream_help_twins_none
import nuvio.composeapp.generated.resources.stream_help_why
import nuvio.composeapp.generated.resources.stream_help_wrong_title
import org.jetbrains.compose.resources.stringResource

/** What the help needs to know about the title whose sources are on show. */
internal class StreamHelp(
    val title: String,
    val type: String,
    val metaId: String,
    val onRetry: () -> Unit,
    val onOpenTitle: (MetaPreview) -> Unit,
)

internal val LocalStreamHelp = staticCompositionLocalOf<StreamHelp?> { null }

internal enum class SourceVerdict { Answered, Failed, NotMeant }

/** Every source with what it said, the ones that failed first. */
internal fun sourceVerdicts(groups: List<AddonStreamGroup>, installed: List<String>): List<Pair<String, SourceVerdict>> {
    val asked = groups.distinctBy(AddonStreamGroup::addonName).map { group ->
        group.addonName to if (group.error != null) SourceVerdict.Failed else SourceVerdict.Answered
    }
    val names = asked.mapTo(mutableSetOf()) { it.first }
    return asked.sortedBy { if (it.second == SourceVerdict.Failed) 0 else 1 } +
        installed.distinct().filterNot { it in names }.map { it to SourceVerdict.NotMeant }
}

/** Nothing was found: says which source is the reason and offers the same title from elsewhere. */
@Composable
internal fun NoStreamHelp(groups: List<AddonStreamGroup>) {
    val help = LocalStreamHelp.current ?: return
    val tokens = MaterialTheme.nuvio
    val verdicts = remember(groups) {
        sourceVerdicts(
            groups = groups,
            installed = AddonRepository.uiState.value.addons.enabledAddons()
                .filter { addon -> addon.manifest?.resources?.any { it.name == "stream" } == true }
                .map { it.displayTitle },
        )
    }
    Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (verdicts.isNotEmpty()) {
            Text(
                text = stringResource(Res.string.stream_help_why),
                style = MaterialTheme.typography.titleMedium,
                color = tokens.colors.textPrimary,
            )
            verdicts.forEach { (name, verdict) ->
                Row(modifier = Modifier.widthIn(max = 520.dp).fillMaxWidth()) {
                    Text(
                        text = when (verdict) {
                            SourceVerdict.Answered -> "✓"
                            SourceVerdict.Failed -> "✗"
                            SourceVerdict.NotMeant -> "–"
                        },
                        modifier = Modifier.width(24.dp),
                        color = tokens.colors.textMuted,
                    )
                    Column {
                        Text(text = name, style = MaterialTheme.typography.bodyMedium, color = tokens.colors.textPrimary)
                        Text(
                            text = stringResource(
                                when (verdict) {
                                    SourceVerdict.Answered -> Res.string.stream_help_answered
                                    SourceVerdict.Failed -> Res.string.stream_help_failed
                                    SourceVerdict.NotMeant -> Res.string.stream_help_not_meant
                                },
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = tokens.colors.textMuted,
                        )
                    }
                }
            }
        }
        TextButton(onClick = help.onRetry) {
            Text(stringResource(Res.string.action_retry), color = tokens.colors.textPrimary)
        }
        SameTitleElsewhere(help)
    }
}

/** Below a list with sources: a quiet way out when they belong to another film of that name. */
@Composable
internal fun WrongTitleHelp() {
    val help = LocalStreamHelp.current ?: return
    var open by remember(help.metaId) { mutableStateOf(false) }
    Column(
        modifier = Modifier.fillMaxWidth().padding(20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (open) {
            SameTitleElsewhere(help)
        } else {
            Text(
                text = stringResource(Res.string.stream_help_wrong_title),
                modifier = Modifier.clickable { open = true }.padding(12.dp),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.nuvio.colors.textMuted,
            )
        }
    }
}

@Composable
private fun SameTitleElsewhere(help: StreamHelp) {
    val tokens = MaterialTheme.nuvio
    val twins by produceState<List<MetaPreview>?>(null, help.metaId) {
        value = runCatching {
            SearchRepository.lookUp(help.title, AddonRepository.uiState.value.addons)
                .sameTitleElsewhere(help.title, help.type, help.metaId)
        }.getOrDefault(emptyList())
    }
    val found = twins
    Text(
        text = stringResource(
            when {
                found == null -> Res.string.stream_help_searching
                found.isEmpty() -> Res.string.stream_help_twins_none
                else -> Res.string.stream_help_twins
            },
        ),
        modifier = Modifier.padding(top = 12.dp),
        style = if (found.isNullOrEmpty()) MaterialTheme.typography.bodySmall else MaterialTheme.typography.titleMedium,
        color = if (found.isNullOrEmpty()) tokens.colors.textMuted else tokens.colors.textPrimary,
        textAlign = TextAlign.Center,
    )
    if (!found.isNullOrEmpty()) {
        LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            items(found, key = MetaPreview::stableKey) { item ->
                HomePosterCard(item = item, onClick = { help.onOpenTitle(item) })
            }
        }
    }
}
