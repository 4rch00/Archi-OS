package com.nuvio.app.features.iptv

/** One VOD group as Manage VOD Groups shows it (the TV app's VodGroupEntry). */
internal data class VodGroupEntry(
    /** The TV's category id: "movie:<playlist>:<category>". */
    val uid: String,
    /** The provider's name for the group. */
    val defaultName: String,
    /** The name to show: [defaultName] unless you renamed it. */
    val name: String,
    val visible: Boolean,
    val kind: VodKind,
    /** The sort picked for this group, or null to follow the default sort. */
    val sort: String? = null,
    val count: Int = 0,
)

/**
 * VOD groups: a movie or series catalogue split by provider category, in your order, with your
 * names — hidden ones left out of the pages. The saved form matches the TV app's keys
 * (vod_hidden_categories, vod_group_order, vod_group_names, vod_sorts), so the choices sync.
 */
internal object IptvVodGroups {
    /** Every group in [items] (either kind), in your order, hidden ones included. */
    fun entries(items: List<VodItem>, settings: IptvSettings): List<VodGroupEntry> {
        val orderIndex = settings.vodGroupOrder.withIndex().associate { (i, uid) -> uid to i }
        val byUid = LinkedHashMap<String, VodGroupEntry>()
        val appearance = HashMap<String, Int>()
        items.forEachIndexed { index, item ->
            val uid = item.categoryUid()
            appearance.putIfAbsent(uid, index)
            val existing = byUid[uid]
            byUid[uid] = if (existing == null) {
                VodGroupEntry(
                    uid = uid,
                    defaultName = item.group,
                    name = settings.vodGroupNames[uid]?.takeIf { it.isNotBlank() } ?: item.group,
                    visible = uid !in settings.vodHiddenCategories,
                    kind = item.kind,
                    sort = settings.vodGroupSorts[uid],
                    count = 1,
                )
            } else {
                existing.copy(count = existing.count + 1)
            }
        }
        return byUid.values.sortedWith(
            compareBy({ orderIndex[it.uid] ?: Int.MAX_VALUE }, { appearance[it.uid] ?: Int.MAX_VALUE }),
        )
    }

    /** The titles left after the hidden groups are taken out. */
    fun visibleItems(items: List<VodItem>, settings: IptvSettings): List<VodItem> {
        if (settings.vodHiddenCategories.isEmpty()) return items
        val hidden = settings.vodHiddenCategories.toSet()
        return items.filter { it.categoryUid() !in hidden }
    }

    /** What Manage VOD Groups saves when you press Done. */
    data class Saved(
        val hidden: List<String>,
        val order: List<String>,
        val names: Map<String, String>,
        val sorts: Map<String, String>,
    )

    fun savedFrom(entries: List<VodGroupEntry>): Saved = Saved(
        hidden = entries.filter { !it.visible }.map { it.uid },
        order = entries.map { it.uid },
        names = entries
            .filter { it.name.isNotBlank() && it.name != it.defaultName }
            .associate { it.uid to it.name },
        sorts = entries.mapNotNull { e -> e.sort?.let { e.uid to it } }.toMap(),
    )

    /** [settings] with the Manage VOD Groups choices applied. */
    fun applyTo(settings: IptvSettings, saved: Saved): IptvSettings = settings.copy(
        vodHiddenCategories = saved.hidden,
        vodGroupOrder = saved.order,
        vodGroupNames = saved.names,
        vodGroupSorts = saved.sorts,
    )

    /** Back to defaults: every group shown, provider order and names. */
    fun reset(settings: IptvSettings): IptvSettings = settings.copy(
        vodHiddenCategories = emptyList(),
        vodGroupOrder = emptyList(),
        vodGroupNames = emptyMap(),
        vodGroupSorts = emptyMap(),
    )
}

/** The quality a provider title's name announces ("4K HEVC", "1080p"), or null when it doesn't. */
internal fun vodQualityOf(name: String): String? {
    val n = name.lowercase()
    return when {
        Regex("""\b(4k|uhd|2160p)\b""").containsMatchIn(n) -> "4K"
        Regex("""\b(fhd|1080p)\b""").containsMatchIn(n) -> "Full HD"
        Regex("""\b(hd|720p)\b""").containsMatchIn(n) -> "HD"
        Regex("""\b(sd|480p)\b""").containsMatchIn(n) -> "SD"
        else -> null
    }?.let { q -> if (Regex("""\b(hevc|x265|h265)\b""").containsMatchIn(n)) "$q HEVC" else q }
}
