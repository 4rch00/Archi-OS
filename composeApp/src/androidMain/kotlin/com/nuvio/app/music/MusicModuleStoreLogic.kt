package com.nuvio.app.music

/**
 * One thing the module store can add: a module from a catalog or a pack from the signed essentials list. Both are
 * shown, searched and added the same way, so the screens work on this one shape.
 */
internal data class MusicStoreItem(
    /** Stable across refreshes; the key the store uses for "adding" and "failed" bookkeeping. */
    val key: String,
    val sourceId: String,
    val name: String,
    val author: String?,
    val description: String,
    /** What Add installs from: a GitHub project or release, or an https zip. */
    val url: String,
    val icon: String?,
    /** The module's id when the list gave one, already cleaned the way installed ids are. */
    val id: String?,
    val version: String?,
    /** One of [MusicModuleCategories.ALL]. */
    val category: String,
    val flairs: List<String>,
    val kinds: List<String>,
    val compatibility: MusicModuleCompatibility,
    val entry: MusicModuleCatalogEntry?,
    val essential: MusicModuleEssential?,
) {
    val isEssential: Boolean get() = essential != null
    val worksNow: Boolean get() = compatibility == MusicModuleCompatibility.WORKS_NOW
}

/** What the Add button on a module shows. */
internal enum class MusicStoreAddState { ADD, ADDING, ADDED, UPDATE, RETRY }

/** A run of modules under one category heading. */
internal data class MusicStoreGroup(val category: String, val items: List<MusicStoreItem>)

/** The colour family of a flair pill. Mochy's words are mapped to the same families. */
internal enum class MusicStoreTone { GREEN, AMBER, BLUE, PINK, NEUTRAL }

/** The store's pure rules: what is listed, in what order, what a search finds and what the buttons say. */
internal object MusicStoreLogic {
    private const val FEATURED_FALLBACK = 6

    fun key(entry: MusicModuleCatalogEntry): String = "m:" + entry.url
    fun key(pack: MusicModuleEssential): String = "p:" + pack.sourceId + ":" + pack.id

    /** The key under which an update of an installed module is tracked while it runs. */
    fun updateKey(moduleId: String): String = "u:$moduleId"

    fun item(entry: MusicModuleCatalogEntry): MusicStoreItem = MusicStoreItem(
        key = key(entry),
        sourceId = entry.sourceId,
        name = entry.name,
        author = entry.author?.takeIf { it.isNotBlank() },
        description = entry.description,
        url = entry.url,
        icon = entry.icon,
        id = entry.id,
        version = entry.version?.takeIf { it.isNotBlank() },
        category = entry.category,
        flairs = entry.flairs,
        kinds = entry.kinds,
        compatibility = entry.compatibility,
        entry = entry,
        essential = null,
    )

    fun item(pack: MusicModuleEssential): MusicStoreItem = MusicStoreItem(
        key = key(pack),
        sourceId = pack.sourceId,
        name = pack.name,
        author = pack.author.takeIf { it.isNotBlank() },
        description = pack.description,
        url = pack.link,
        icon = pack.icon,
        id = MusicModuleSecurity.sanitizeId(pack.id),
        version = pack.version?.takeIf { it.isNotBlank() },
        category = MusicModuleCategories.PACKS,
        flairs = emptyList(),
        kinds = pack.kinds,
        compatibility = pack.compatibility,
        entry = null,
        essential = pack,
    )

    /** Every module and pack the enabled sources list, once each, in the store's order. */
    fun items(entries: List<MusicModuleCatalogEntry>, essentials: List<MusicModuleEssential>): List<MusicStoreItem> =
        sorted((essentials.map { item(it) } + entries.map { item(it) }).distinctBy { it.key })

    /** Working modules first, then by name. Ties keep a steady order by link. */
    fun sorted(items: List<MusicStoreItem>): List<MusicStoreItem> = items.sortedWith(order)

    private val order: Comparator<MusicStoreItem> = compareBy<MusicStoreItem>(
        { if (it.worksNow) 0 else 1 },
        { it.name.lowercase() },
        { it.url },
    )

    // ---- search and categories ----

    /** The words of a search, lower case. Blank means no search. */
    fun tokens(query: String): List<String> =
        query.lowercase().split(' ', '\t', ',').map { it.trim() }.filter { it.isNotEmpty() }

    private fun haystack(item: MusicStoreItem): String = buildString {
        append(item.name).append(' ')
        item.author?.let { append(it).append(' ') }
        append(item.description).append(' ')
        append(item.category).append(' ')
        item.flairs.forEach { append(it).append(' ') }
        item.kinds.forEach { append(it).append(' ') }
        item.id?.let { append(it) }
    }.lowercase()

    /** How close a hit is: 0 the name starts with the whole search, 1 the name has it, 2 the author, 3 anywhere else. */
    private fun rank(item: MusicStoreItem, query: String): Int {
        val q = query.trim().lowercase()
        val name = item.name.lowercase()
        return when {
            name.startsWith(q) -> 0
            name.contains(q) -> 1
            item.author?.lowercase()?.contains(q) == true -> 2
            else -> 3
        }
    }

    /** Items that carry every word of [query], best matches first. A blank query returns everything in store order. */
    fun search(items: List<MusicStoreItem>, query: String): List<MusicStoreItem> {
        val words = tokens(query)
        if (words.isEmpty()) return sorted(items)
        val phrase = words.joinToString(" ")
        return items.filter { item -> val text = haystack(item); words.all { it in text } }
            .sortedWith(compareBy<MusicStoreItem> { rank(it, phrase) }.then(order))
    }

    /** One category's items; a null category is every item. */
    fun inCategory(items: List<MusicStoreItem>, category: String?): List<MusicStoreItem> =
        if (category == null) sorted(items) else sorted(items.filter { it.category == category })

    /** The categories that have something in them, in the store's shelf order, with their counts. */
    fun categoryCounts(items: List<MusicStoreItem>): List<Pair<String, Int>> {
        val counts = items.groupingBy { it.category }.eachCount()
        val known = MusicModuleCategories.ALL.filter { (counts[it] ?: 0) > 0 }.map { it to counts.getValue(it) }
        // a category outside the known shelves would be dropped silently otherwise
        val rest = counts.filterKeys { it !in MusicModuleCategories.ALL }.entries.sortedBy { it.key }.map { it.key to it.value }
        return known + rest
    }

    /** Items grouped by category, shelves in order, each group in store order. Empty groups are left out. */
    fun groupByCategory(items: List<MusicStoreItem>): List<MusicStoreGroup> {
        val byCategory = items.groupBy { it.category }
        val shelves = categoryCounts(items).map { it.first }
        return shelves.mapNotNull { category -> byCategory[category]?.let { MusicStoreGroup(category, sorted(it)) } }
    }

    // ---- featured ----

    /** The essentials packs, working ones first. */
    fun essentials(items: List<MusicStoreItem>): List<MusicStoreItem> = sorted(items.filter { it.isEssential })

    /**
     * What the home shows up top: the essentials packs when the list has any, otherwise the first few modules that
     * work in this version (ones with a picture first).
     */
    fun featured(items: List<MusicStoreItem>): List<MusicStoreItem> {
        val packs = essentials(items)
        if (packs.isNotEmpty()) return packs
        return sorted(items.filter { it.worksNow })
            .sortedBy { if (it.icon != null) 0 else 1 }
            .take(FEATURED_FALLBACK)
    }

    // ---- what is already in ----

    private fun sameLink(a: String?, b: String?): Boolean {
        if (a.isNullOrBlank() || b.isNullOrBlank()) return false
        return a.trim().trimEnd('/').equals(b.trim().trimEnd('/'), ignoreCase = true)
    }

    private fun sameGitHubProject(a: String?, b: String?): Boolean {
        val x = a?.let(MusicModuleGitHub::parse) ?: return false
        val y = b?.let(MusicModuleGitHub::parse) ?: return false
        return x.owner.equals(y.owner, ignoreCase = true) && x.repo.equals(y.repo, ignoreCase = true)
    }

    /** The installed module this item is a copy of, matched by id, by link, or by GitHub project. */
    fun installedFor(item: MusicStoreItem, installed: List<InstalledModule>): InstalledModule? =
        installed.firstOrNull { module ->
            (item.id != null && module.id.equals(item.id, ignoreCase = true)) ||
                sameLink(module.source.url, item.url) ||
                sameGitHubProject(module.source.url, item.url) ||
                (module.source.owner != null && module.source.repo != null &&
                    sameGitHubProject("https://github.com/${module.source.owner}/${module.source.repo}", item.url))
        }

    /**
     * What the Add button shows. Adding wins (also while an update of the matching module runs), then Added (or
     * Update when a newer copy waits), then Retry after a failed try, else plain Add.
     */
    fun addState(
        item: MusicStoreItem,
        installed: List<InstalledModule>,
        working: Set<String>,
        failed: Set<String>,
    ): MusicStoreAddState {
        val module = installedFor(item, installed)
        if (item.key in working || (module != null && updateKey(module.id) in working)) return MusicStoreAddState.ADDING
        if (module != null) {
            return if (module.updateAvailable && module.source.canUpdate) MusicStoreAddState.UPDATE else MusicStoreAddState.ADDED
        }
        return if (item.key in failed) MusicStoreAddState.RETRY else MusicStoreAddState.ADD
    }

    /** Items from [candidates] that a batch add would still add: not in yet and not being added right now. */
    fun toAdd(candidates: List<MusicStoreItem>, installed: List<InstalledModule>, working: Set<String>): List<MusicStoreItem> =
        candidates.filter { addState(it, installed, working, emptySet()).let { s -> s == MusicStoreAddState.ADD || s == MusicStoreAddState.RETRY } }

    // ---- updates ----

    /** Installed modules with a newer copy waiting that can be fetched again, by name. */
    fun updatable(installed: List<InstalledModule>): List<InstalledModule> =
        installed.filter { it.updateAvailable && it.source.canUpdate }.sortedBy { it.name.lowercase() }

    /** What "Update all" updates: every updatable module that is not already being updated. */
    fun updateAllSelection(installed: List<InstalledModule>, working: Set<String>): List<InstalledModule> =
        updatable(installed).filter { updateKey(it.id) !in working }

    // ---- what the page says about the lists ----

    /** True when some enabled list on screen is the last copy saved on the phone, not one fetched just now. */
    fun showingSavedList(snapshots: Collection<MusicModuleCatalogSnapshot>): Boolean =
        snapshots.any { it.source.enabled && it.fromCache && it.fetchedAt != null && (it.entries.isNotEmpty() || it.essentials.isNotEmpty()) }

    /** The different reasons the last refresh failed for enabled lists, in the order met. */
    fun problems(snapshots: Collection<MusicModuleCatalogSnapshot>): List<MusicModuleProblem> =
        snapshots.filter { it.source.enabled }.mapNotNull { it.problem }.distinct()

    // ---- flairs ----

    /** The colour family of a flair, read from its words the way Mochy's store reads them. */
    fun toneOf(flair: String): MusicStoreTone {
        val word = flair.trim().lowercase()
        return when {
            listOf("hi-res", "hires", "hi res", "lossless", "flac", "24-bit", "24bit").any { it in word } -> MusicStoreTone.BLUE
            listOf("must have", "must-have", "essential", "recommended").any { it in word } -> MusicStoreTone.GREEN
            listOf("paid", "premium", "beta", "experimental").any { it in word } -> MusicStoreTone.AMBER
            listOf("minigame", "game").any { it in word } -> MusicStoreTone.PINK
            else -> MusicStoreTone.NEUTRAL
        }
    }
}
