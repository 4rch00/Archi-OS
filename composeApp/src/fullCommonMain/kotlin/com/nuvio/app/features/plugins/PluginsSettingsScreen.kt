package com.nuvio.app.features.plugins

import com.nuvio.app.core.ui.NuvioToastController
import com.nuvio.app.core.i18n.tr
import androidx.compose.foundation.clickable
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.TextButton
import androidx.compose.ui.draw.scale
import androidx.compose.ui.text.font.FontWeight
import com.nuvio.app.features.settings.SettingsGroup
import com.nuvio.app.features.settings.SettingsGroupDivider
import com.nuvio.app.features.settings.SettingsSwitchRow
import nuvio.composeapp.generated.resources.plugins_kind_movies
import nuvio.composeapp.generated.resources.plugins_kind_series
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuvio.app.core.ui.NuvioIconActionButton
import com.nuvio.app.core.ui.NuvioInputField
import com.nuvio.app.features.plugins.runtime.PluginRuntime
import kotlinx.coroutines.launch
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.plugins_badge_providers
import nuvio.composeapp.generated.resources.plugins_badge_refreshing
import nuvio.composeapp.generated.resources.plugins_button_install_repo
import nuvio.composeapp.generated.resources.plugins_button_installing
import nuvio.composeapp.generated.resources.plugins_button_test_provider
import nuvio.composeapp.generated.resources.plugins_button_testing
import nuvio.composeapp.generated.resources.plugins_cd_delete_repo
import nuvio.composeapp.generated.resources.plugins_cd_refresh_repo
import nuvio.composeapp.generated.resources.plugins_empty_repos_subtitle
import nuvio.composeapp.generated.resources.plugins_empty_repos_title
import nuvio.composeapp.generated.resources.plugins_enable_globally_desc
import nuvio.composeapp.generated.resources.plugins_enable_globally_title
import nuvio.composeapp.generated.resources.plugins_error_enter_repo_url
import nuvio.composeapp.generated.resources.plugins_group_by_repo_desc
import nuvio.composeapp.generated.resources.plugins_group_by_repo_title
import nuvio.composeapp.generated.resources.plugins_input_manifest_placeholder
import nuvio.composeapp.generated.resources.plugins_message_installed
import nuvio.composeapp.generated.resources.plugins_provider_disabled_by_repo
import nuvio.composeapp.generated.resources.plugins_provider_version
import nuvio.composeapp.generated.resources.plugins_repo_fallback_label
import nuvio.composeapp.generated.resources.plugins_repo_version
import nuvio.composeapp.generated.resources.plugins_test_error_title
import nuvio.composeapp.generated.resources.plugins_test_failed
import nuvio.composeapp.generated.resources.plugins_test_results_count
import org.jetbrains.compose.resources.stringResource

@Composable
fun PluginsSettingsPageContent(
    modifier: Modifier = Modifier,
) {
    LaunchedEffect(Unit) {
        PluginRepository.initialize()
    }

    val uiState by PluginRepository.uiState.collectAsStateWithLifecycle()
    val coroutineScope = rememberCoroutineScope()

    var repositoryUrl by rememberSaveable { mutableStateOf("") }
    var message by rememberSaveable { mutableStateOf<String?>(null) }
    var isAdding by remember { mutableStateOf(false) }

    var testingScraperId by remember { mutableStateOf<String?>(null) }
    val testResults = remember { mutableStateMapOf<String, List<PluginRuntimeResult>>() }

    var configuringScraper by remember { mutableStateOf<PluginScraper?>(null) }
    var configuringLayout by remember { mutableStateOf<String?>(null) }

    val sortedRepos = remember(uiState.repositories) {
        uiState.repositories.sortedBy { it.name.lowercase() }
    }
    val repositoryNameByUrl = remember(sortedRepos) {
        sortedRepos.associate { it.manifestUrl to it.name }
    }
    val sortedScrapers = remember(uiState.scrapers, repositoryNameByUrl) {
        uiState.scrapers.sortedWith(
            compareBy<PluginScraper>(
                { repositoryNameByUrl[it.repositoryUrl]?.lowercase() ?: it.repositoryUrl.lowercase() },
                { it.name.lowercase() },
            ),
        )
    }

    val repoFallbackLabel = stringResource(Res.string.plugins_repo_fallback_label)
    val testFailedDefault = stringResource(Res.string.plugins_test_failed)
    val testErrorTitle = stringResource(Res.string.plugins_test_error_title)
    val installedTemplate = stringResource(Res.string.plugins_message_installed)
    val enterRepoUrlError = stringResource(Res.string.plugins_error_enter_repo_url)

    fun test(scraper: PluginScraper) {
        testingScraperId = scraper.id
        coroutineScope.launch {
            testResults[scraper.id] = PluginRepository.testScraper(scraper.id).getOrElse { error ->
                listOf(PluginRuntimeResult(title = testErrorTitle, name = error.message ?: testFailedDefault, url = "about:error"))
            }
            testingScraperId = null
        }
    }

    fun install() {
        val requested = repositoryUrl.trim()
        if (requested.isBlank()) {
            message = enterRepoUrlError
            return
        }
        isAdding = true
        message = null
        coroutineScope.launch {
            message = when (val result = PluginRepository.addRepository(requested)) {
                is AddPluginRepositoryResult.Success -> {
                    repositoryUrl = ""
                    installedTemplate.replace("%1\$s", result.repository.name)
                }
                is AddPluginRepositoryResult.Error -> result.message
            }
            isAdding = false
        }
    }

    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        SettingsGroup(isTablet = true) {
            SettingsSwitchRow(
                title = stringResource(Res.string.plugins_enable_globally_title),
                description = stringResource(Res.string.plugins_enable_globally_desc),
                checked = uiState.pluginsEnabled,
                isTablet = true,
                onCheckedChange = { PluginRepository.setPluginsEnabled(it) },
            )
            SettingsGroupDivider(isTablet = true)
            SettingsSwitchRow(
                title = stringResource(Res.string.plugins_group_by_repo_title),
                description = stringResource(Res.string.plugins_group_by_repo_desc),
                checked = uiState.groupStreamsByRepository,
                isTablet = true,
                onCheckedChange = { PluginRepository.setGroupStreamsByRepository(it) },
            )
        }

        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(Modifier.weight(1f)) {
                NuvioInputField(
                    value = repositoryUrl,
                    onValueChange = {
                        repositoryUrl = it
                        message = null
                    },
                    placeholder = stringResource(Res.string.plugins_input_manifest_placeholder),
                )
            }
            SmallButton(
                text = stringResource(if (isAdding) Res.string.plugins_button_installing else Res.string.plugins_button_install_repo),
                enabled = repositoryUrl.isNotBlank() && !isAdding,
                onClick = ::install,
            )
        }
        message?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }

        com.nuvio.app.features.streams.SourceOrderRow()

        if (sortedRepos.isEmpty()) {
            Text(stringResource(Res.string.plugins_empty_repos_title), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface)
            Text(stringResource(Res.string.plugins_empty_repos_subtitle), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }

        // Every collection with its plugins below it, in one card.
        sortedScrapers.groupBy { it.repositoryUrl }.let { byRepository -> (sortedRepos.map { it.manifestUrl } + byRepository.keys).distinct().map { it to byRepository[it].orEmpty() } }
            .forEach { (url, scrapers) ->
                val repo = sortedRepos.firstOrNull { it.manifestUrl == url }
                val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
                var open by androidx.compose.runtime.saveable.rememberSaveable(url) { mutableStateOf(true) }
                SettingsGroup(isTablet = true) {
                    Row(Modifier.fillMaxWidth().clickable { open = !open }.padding(start = 16.dp, end = 6.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                repo?.name ?: url.fallbackRepositoryLabel(repoFallbackLabel),
                                style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                repo?.errorMessage ?: listOfNotNull(
                                    stringResource(Res.string.plugins_badge_providers, scrapers.size),
                                    repo?.version?.let { stringResource(Res.string.plugins_repo_version, it) },
                                    stringResource(Res.string.plugins_badge_refreshing).takeIf { repo?.isRefreshing == true },
                                ).joinToString(" · "),
                                style = MaterialTheme.typography.bodySmall,
                                color = if (repo?.errorMessage != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Text(url, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.outline)
                        }
                        val copied = tr("Address copied")
                        NuvioIconActionButton(
                            icon = Icons.Rounded.ContentCopy, contentDescription = tr("Copy address"), tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            onClick = {
                                clipboard.setText(androidx.compose.ui.text.AnnotatedString(url))
                                NuvioToastController.show(copied)
                            },
                        )
                        if (repo != null) {
                            NuvioIconActionButton(
                                icon = Icons.Rounded.Refresh, contentDescription = stringResource(Res.string.plugins_cd_refresh_repo), tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                onClick = { PluginRepository.refreshRepository(url, pushAfterRefresh = true) },
                            )
                            NuvioIconActionButton(
                                icon = Icons.Rounded.Delete, contentDescription = stringResource(Res.string.plugins_cd_delete_repo), tint = MaterialTheme.colorScheme.error,
                                onClick = { PluginRepository.removeRepository(url) },
                            )
                        }
                        NuvioIconActionButton(
                            icon = if (open) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore, contentDescription = if (open) tr("Fold up") else tr("Unfold"),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant, onClick = { open = !open },
                        )
                    }
                    if (open) scrapers.forEach { scraper ->
                        SettingsGroupDivider(isTablet = true)
                        PluginRow(
                            scraper = scraper,
                            testing = testingScraperId == scraper.id,
                            results = testResults[scraper.id],
                            onTest = { test(scraper) },
                            onSettings = {
                                coroutineScope.launch {
                                    PluginRuntime.getPluginSettingsLayout(scraper.code, scraper.id)?.let { layout ->
                                        configuringScraper = scraper
                                        configuringLayout = layout
                                    }
                                }
                            },
                        )
                    }
                }
            }
    }

    if (configuringScraper != null && configuringLayout != null) {
        PluginSettingsDialog(
            scraperId = configuringScraper!!.id,
            scraperName = configuringScraper!!.name,
            layoutJson = configuringLayout!!,
            onDismiss = {
                configuringScraper = null
                configuringLayout = null
            }
        )
    }
}

/** One plugin, laid out as on the TV: its name and what it finds on the left, trying it out and the switch on the right. */
@Composable
internal fun PluginRow(scraper: PluginScraper, testing: Boolean, results: List<PluginRuntimeResult>?, onTest: () -> Unit, onSettings: () -> Unit) {
    val quiet = MaterialTheme.colorScheme.onSurfaceVariant
    Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 12.dp, top = 5.dp, bottom = 5.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Column(Modifier.weight(1f)) {
                Text(scraper.name, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = if (scraper.enabled) MaterialTheme.colorScheme.onSurface else quiet, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val kinds = scraper.supportedTypes.mapNotNull { type ->
                    when (type.lowercase()) {
                        "movie" -> stringResource(Res.string.plugins_kind_movies)
                        "tv", "series", "show" -> stringResource(Res.string.plugins_kind_series)
                        else -> null
                    }
                }.distinct().joinToString(", ")
                Text(
                    listOf(
                        kinds, stringResource(Res.string.plugins_provider_version, scraper.version), scraper.description,
                        if (scraper.manifestEnabled) "" else stringResource(Res.string.plugins_provider_disabled_by_repo),
                    ).filter(String::isNotBlank).joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall, color = quiet, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
            if (scraper.hasSettings) {
                IconButton(onClick = onSettings) { Icon(Icons.Rounded.Settings, contentDescription = null, tint = quiet, modifier = Modifier.size(18.dp)) }
            }
            SmallButton(stringResource(if (testing) Res.string.plugins_button_testing else Res.string.plugins_button_test_provider), enabled = !testing, onClick = onTest)
            Switch(
                checked = scraper.enabled, enabled = scraper.manifestEnabled, modifier = Modifier.scale(0.8f),
                onCheckedChange = { PluginRepository.toggleScraper(scraper.id, it) },
            )
        }
        if (results != null) {
            Text(stringResource(Res.string.plugins_test_results_count, results.count { it.url != "about:error" }), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurface)
            results.take(5).forEach { result ->
                Text("· " + listOfNotNull(result.title, result.name).distinct().joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = quiet, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
private fun SmallButton(text: String, enabled: Boolean, onClick: () -> Unit) = TextButton(
    onClick = onClick, enabled = enabled, contentPadding = PaddingValues(horizontal = 14.dp, vertical = 4.dp),
    colors = ButtonDefaults.textButtonColors(containerColor = MaterialTheme.colorScheme.surfaceVariant, contentColor = MaterialTheme.colorScheme.onSurface),
) { Text(text, style = MaterialTheme.typography.labelLarge, maxLines = 1) }

private fun String.fallbackRepositoryLabel(fallback: String): String {
    val withoutQuery = substringBefore("?")
    val withoutManifest = withoutQuery.removeSuffix("/manifest.json")
    val host = withoutManifest.substringAfter("://", withoutManifest).substringBefore('/')
    return host.ifBlank {
        withoutManifest.substringAfterLast('/').ifBlank { fallback }
    }
}
