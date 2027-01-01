package com.nuvio.app.features.home

import com.nuvio.app.core.i18n.localizedMediaTypeLabel
import com.nuvio.app.features.addons.AddonCatalog
import com.nuvio.app.features.addons.AddonManifest
import com.nuvio.app.features.addons.ManagedAddon
import com.nuvio.app.features.addons.enabledAddons
import com.nuvio.app.features.catalog.supportsPagination
import com.nuvio.app.features.servers.ServerCatalog
import kotlinx.coroutines.runBlocking
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.home_catalog_default_title
import org.jetbrains.compose.resources.getString

data class HomeCatalogDefinition(
    val key: String,
    val defaultTitle: String,
    val catalogName: String,
    val addonName: String,
    val manifestUrl: String,
    val type: String,
    val catalogId: String,
    val supportsPagination: Boolean,
    val descriptorSignature: String,
    val serverConnectionId: String? = null,
) {
    val cacheKey: String
        get() = "$key|$descriptorSignature"

    fun titleFor(showCatalogType: Boolean): String =
        if (showCatalogType) defaultTitle else catalogName
}

fun buildAddonCatalogRefreshSignature(addons: List<ManagedAddon>): List<String> =
    addons.enabledAddons().map { addon ->
        val signature = CatalogDescriptorSignature()
        signature.addAddon(addon)
        addon.manifest?.let { manifest ->
            signature.addManifest(manifest)
            manifest.catalogs.forEach(signature::addCatalog)
        }
        signature.value()
    }.sorted()

fun buildHomeCatalogDefinitions(addons: List<ManagedAddon>): List<HomeCatalogDefinition> =
    addons.enabledAddons().mapNotNull { addon ->
        val manifest = addon.manifest ?: return@mapNotNull null
        addon to manifest
    }.let { active ->
        if (active.isEmpty()) return@let emptyList()
        // Some add-ons bring hundreds of catalogs, and this runs on every change of any add-on: the words
        // are looked up once, and an add-on that is still the same one is not gone through again.
        val words = TitleWords(runBlocking { getString(Res.string.home_catalog_default_title, NAME, LABEL) }, localizedMediaTypeLabel("movie"))
        val before = built
        val now = active.associate { (addon, manifest) ->
            val known = before[addon.manifestUrl]?.takeIf { it.words == words && it.manifest === manifest && it.name == addon.userSetName && it.title == addon.displayTitle }
            addon.manifestUrl to (known ?: BuiltCatalogs(words, manifest, addon.userSetName, addon.displayTitle, catalogDefinitions(addon, manifest, words)))
        }
        built = now
        active.flatMap { (addon, _) -> now.getValue(addon.manifestUrl).definitions }
    }.distinctBy(HomeCatalogDefinition::key) + ServerCatalog.homeDefinitions()

private const val NAME = "\u0001"
private const val LABEL = "\u0002"

/** [pattern]: how a title is put together in this language; [probe] changes with the language too. */
private data class TitleWords(val pattern: String, val probe: String)

private class BuiltCatalogs(val words: TitleWords, val manifest: AddonManifest, val name: String?, val title: String, val definitions: List<HomeCatalogDefinition>)

private var built: Map<String, BuiltCatalogs> = emptyMap()

private fun catalogDefinitions(addon: ManagedAddon, manifest: AddonManifest, words: TitleWords): List<HomeCatalogDefinition> {
    val labels = HashMap<String, String>()
    val start = CatalogDescriptorSignature().apply {
        addAddon(addon)
        addManifest(manifest)
    }
    return manifest.catalogs
            .filter { catalog -> catalog.extra.none { it.isRequired } }
            .map { catalog ->
                HomeCatalogDefinition(
                    key = homeRowKey(manifest.id, catalog),
                    defaultTitle = words.pattern.replace(LABEL, labels.getOrPut(catalog.type) { localizedMediaTypeLabel(catalog.type) }).replace(NAME, catalog.name),
                    catalogName = catalog.name,
                    addonName = addon.displayTitle,
                    manifestUrl = addon.manifestUrl,
                    type = catalog.type,
                    catalogId = catalog.id,
                    supportsPagination = catalog.supportsPagination(),
                    descriptorSignature = start.with(catalog),
                )
            }
}

private class CatalogDescriptorSignature(private var hash: Long = -3750763034362895579L) {
    /** What follows [catalog] is not added here. */
    fun with(catalog: AddonCatalog): String = CatalogDescriptorSignature(hash).apply { addCatalog(catalog) }.value()

    fun add(value: String?) {
        val text = value.orEmpty()
        mix(text.length)
        text.forEach { character -> mix(character.code) }
    }

    fun add(value: Boolean) {
        mix(if (value) 1 else 0)
    }

    fun add(value: Int?) {
        mix(value ?: Int.MIN_VALUE)
    }

    fun addAddon(addon: ManagedAddon) {
        add(addon.userSetName)
        add(addon.enabled)
        // Once its catalogs are known, a check in the background changes nothing here.
        if (addon.manifest == null) {
            add(addon.isRefreshing)
            add(addon.errorMessage)
        }
        add(addon.manifestUrl)
    }

    fun addManifest(manifest: AddonManifest) {
        add(manifest.id)
        add(manifest.name)
        add(manifest.version)
        add(manifest.description)
        add(manifest.logoUrl)
        add(manifest.transportUrl)
        manifest.types.forEach(::add)
        manifest.idPrefixes.forEach(::add)
        manifest.resources.forEach { resource ->
            add(resource.name)
            resource.types.forEach(::add)
            resource.idPrefixes.forEach(::add)
        }
        add(manifest.behaviorHints.configurable)
        add(manifest.behaviorHints.configurationRequired)
        add(manifest.behaviorHints.adult)
        add(manifest.behaviorHints.p2p)
    }

    fun addCatalog(catalog: AddonCatalog) {
        add(catalog.type)
        add(catalog.id)
        add(catalog.name)
        add(catalog.supportsPagination())
        catalog.extra.forEach { extra ->
            add(extra.name)
            add(extra.isRequired)
            extra.options.forEach(::add)
            add(extra.optionsLimit)
        }
    }

    fun value(): String = hash.toULong().toString(16)

    private fun mix(value: Int) {
        hash = (hash xor value.toLong()) * 1099511628211L
    }
}

internal fun String.displayLabel(): String = localizedMediaTypeLabel(this)

internal fun homeRowKey(addonId: String, catalog: AddonCatalog): String = "$addonId:${catalog.type}:${catalog.id}"

/** The catalogs of an add-on that can stand on the start page, with the key of their row. */
internal fun AddonManifest.homeRowKeys(): List<Pair<String, AddonCatalog>> =
    catalogs
        .filter { catalog -> catalog.extra.none { it.isRequired } }
        .map { catalog -> homeRowKey(id, catalog) to catalog }
        .distinctBy { (key, _) -> key }

/** A calm start for a new source: its first rows, no TV channels. */
internal fun AddonManifest.suggestedHomeRows(): Set<String> =
    homeRowKeys()
        .filterNot { (_, catalog) -> isChannelType(catalog.type) }
        .take(SUGGESTED_HOME_ROWS)
        .mapTo(mutableSetOf()) { (key, _) -> key }

private const val SUGGESTED_HOME_ROWS = 3
