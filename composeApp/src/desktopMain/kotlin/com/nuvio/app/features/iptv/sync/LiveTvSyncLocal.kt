package com.nuvio.app.features.iptv.sync

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import com.nuvio.app.features.iptv.IptvAddonChannels
import com.nuvio.app.features.iptv.IptvFavoriteLists
import com.nuvio.app.features.iptv.IptvFavoritesStore
import com.nuvio.app.features.iptv.IptvGuideSource
import com.nuvio.app.features.iptv.IptvGuideSourceStore
import com.nuvio.app.features.iptv.IptvSettings
import com.nuvio.app.features.iptv.IptvSettingsStore
import com.nuvio.app.features.iptv.IptvSource
import com.nuvio.app.features.iptv.IptvSourceStore
import com.nuvio.app.features.iptv.IptvStalker
import com.nuvio.app.features.iptv.IptvTvFavorites
import com.nuvio.app.features.iptv.sync.LiveTvMerge.str
import java.nio.file.Files
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull

/**
 * The desktop's Live TV setup in the TV app's sync format (LiveTvPreferences.exportForSync), so a
 * desktop and a TV share one saved copy.
 *
 * The TV's copy is a dump of all its Live TV settings, and a TV that applies a copy removes every
 * setting the copy doesn't have. So the desktop never sends only what it understands: it starts
 * from the last copy it saw (the "shadow") and replaces just the settings it maps:
 *  - playlists, in order, with their addresses and logins ("playlists");
 *  - guides ("epg_sources"): a playlist's own guide travels as "src-epg:<playlist id>", other
 *    guides are kept in the desktop's guide list;
 *  - the switches and numbers both apps have, hidden groups and group order (TV keys);
 *  - everything else desktop-only under "desktop_…" keys (whole settings file, favourites),
 *    which TVs carry along untouched.
 * Channel favourites and channel order use each app's own channel ids, so they sync between
 * desktops only.
 */
internal object LiveTvSyncLocal {
    private val json = Json { ignoreUnknownKeys = true }

    /** Bumped on every saved change to Live TV data (sync watches it). */
    private val _changes = MutableStateFlow(0)
    val changes: StateFlow<Int> = _changes

    /** Something entered elsewhere in the app that travels in this setup (Seerr, the TMDB key). */
    fun noteAccountChange() = noteChanged()

    /** Bumped after a synced copy was written here: Live TV reloads what it shows. */
    var appliedCount by mutableIntStateOf(0)
        private set

    @Volatile private var applying = false

    fun noteChanged() {
        if (!applying) _changes.value = _changes.value + 1
    }

    fun noteRemoved(ids: Set<String>) {
        if (applying || ids.isEmpty()) return
        synchronized(this) { writeRemoved(removedSourceIds() + ids) }
    }

    /** Playlists and guides removed here since the last sync (they stay removed everywhere). */
    fun removedSourceIds(): Set<String> = runCatching {
        val f = removedFile()
        if (!Files.isRegularFile(f)) emptySet()
        else stringsOf(json.parseToJsonElement(Files.readString(f))).toSet()
    }.getOrDefault(emptySet())

    fun forgetRemovedSources(ids: Set<String>) = synchronized(this) {
        if (ids.isEmpty()) return@synchronized
        writeRemoved(removedSourceIds() - ids)
    }

    private fun removedFile() = IptvSourceStore.dataDir().resolve("livetv-sync-removed.json")

    private fun writeRemoved(ids: Set<String>) {
        runCatching {
            Files.createDirectories(removedFile().parent)
            Files.writeString(removedFile(), JsonArray(ids.sorted().map(::JsonPrimitive)).toString())
        }
    }

    fun sourceGuideId(sourceId: String) = SOURCE_GUIDE_PREFIX + sourceId

    // ------------------------------------------------------------------ export

    fun exportForSync(): JsonObject {
        val shadow = readShadow()
        val out = LinkedHashMap<String, JsonElement>()
        // Everything the last shared copy had (TV-only settings), minus what we map below. This
        // carries the add-on on/off map ("addon_enabled_by_tv") through; merges update it (see LiveTvMerge).
        shadow?.forEach { (k, v) -> if (k !in MAPPED_KEYS && !k.startsWith(DESKTOP_PREFIX) && !com.nuvio.app.core.sync.SharedSources.isOld(k) && k !in com.nuvio.app.core.sync.SharedAccounts.KEYS) out[k] = v }
        out.putAll(com.nuvio.app.core.sync.SharedAccounts.export())

        val sources = IptvSourceStore.load()
        val guides = IptvGuideSourceStore.load()
        val settings = IptvSettingsStore.load()
        val removed = removedSourceIds()

        // Playlists: each desktop source over the shared entry it came from (keeps TV-only fields),
        // then playlists switched off on a TV (the desktop doesn't load those, but keeps them).
        val shadowPlaylists = LiveTvMerge.readSources((shadow?.get(KEY_PLAYLISTS) as? JsonObject)?.str("v"))
        val playlists = ArrayList<JsonElement>()
        sources.filter { !isLocalOnly(it.url) }.forEach { s -> playlists += playlistEntry(s, shadowPlaylists[s.id]) }
        val desktopIds = sources.mapTo(HashSet()) { it.id }
        shadowPlaylists.forEach { (id, o) ->
            if (id !in desktopIds && id !in removed && !loadableHere(o)) playlists += o
        }
        out[KEY_PLAYLISTS] = keepIfSame(shadow, KEY_PLAYLISTS, strEntry(JsonArray(playlists).toString()))

        // Add-on catalogs travel only as playlists (an add-on list is a playlist whose enabled flag is its
        // switch, the same as on the TV). The TV's separate "addon_channels" list is no longer written, and
        // KEY_ADDON_CHANNELS is a mapped key, so the old copy is not carried either.

        // Guides: each playlist's own guide, then the desktop's guide list. A guide read from a
        // file stays here for the same reason a local playlist does.
        val shadowGuides = LiveTvMerge.readSources((shadow?.get(KEY_EPGS) as? JsonObject)?.str("v"))
        val epgs = ArrayList<JsonElement>()
        sources.filter { it.epgUrl.isNotBlank() && !isLocalOnly(it.epgUrl) }.forEach { s ->
            val id = sourceGuideId(s.id)
            epgs += guideEntry(id, "${s.name} guide", s.epgUrl, true, shadowGuides[id])
        }
        guides.filter { !isLocalOnly(it.url) }.forEach { g -> epgs += guideEntry(g.id, g.name, g.url, g.enabled, shadowGuides[g.id]) }
        out[KEY_EPGS] = keepIfSame(shadow, KEY_EPGS, strEntry(JsonArray(epgs).toString()))

        // Settings both apps have, under the TV's names.
        BOOL_KEYS.forEach { (key, get) -> out[key] = keepIfSame(shadow, key, typed("b", JsonPrimitive(get(settings)))) }
        INT_KEYS.forEach { (key, get) -> out[key] = keepIfSame(shadow, key, typed("i", JsonPrimitive(get(settings)))) }
        // An empty list here means "nothing arranged on this computer", not "clear it everywhere":
        // a first combine takes this device's order, and an empty one wiped the TVs' "Your order".
        if (settings.hiddenGroups.isNotEmpty()) {
            out[KEY_HIDDEN_GROUPS] = keepIfSame(
                shadow, KEY_HIDDEN_GROUPS,
                typed("s", JsonArray(tvGroupIds(settings.hiddenGroups, shadow?.get(KEY_HIDDEN_GROUPS), sources).map(::JsonPrimitive))),
            )
        } else {
            shadow?.get(KEY_HIDDEN_GROUPS)?.let { out[KEY_HIDDEN_GROUPS] = it }
        }
        if (settings.customGroupOrder.isNotEmpty()) {
            out[KEY_GROUP_ORDER] = keepIfSame(
                shadow, KEY_GROUP_ORDER,
                strEntry(JsonArray(tvGroupIds(settings.customGroupOrder, shadow?.get(KEY_GROUP_ORDER), sources).map(::JsonPrimitive)).toString()),
            )
        } else {
            shadow?.get(KEY_GROUP_ORDER)?.let { out[KEY_GROUP_ORDER] = it }
        }
        // Renamed groups in the TVs' form: group id -> the name you gave it. Empty here keeps the TVs' names.
        if (settings.groupNames.isNotEmpty()) {
            val names = LinkedHashMap<String, JsonElement>()
            settings.groupNames.forEach { (title, name) ->
                tvGroupIds(listOf(title), null, sources).forEach { names[it] = JsonPrimitive(name) }
            }
            out[KEY_GROUP_NAMES] = keepIfSame(shadow, KEY_GROUP_NAMES, strEntry(JsonObject(names).toString()))
        } else {
            shadow?.get(KEY_GROUP_NAMES)?.let { out[KEY_GROUP_NAMES] = it }
        }

        // On Demand groups, under the TVs' names. Desktop group ids are already the TVs' category
        // ids ("movie:<playlist>:<category>"), so they travel as they are. Empty here keeps the
        // shared choice, like the group order above: it never clears the TVs' groups.
        if (settings.vodHiddenCategories.isNotEmpty()) {
            out[KEY_VOD_HIDDEN] = keepIfSame(
                shadow, KEY_VOD_HIDDEN,
                typed("s", JsonArray(settings.vodHiddenCategories.map(::JsonPrimitive))),
            )
        } else {
            shadow?.get(KEY_VOD_HIDDEN)?.let { out[KEY_VOD_HIDDEN] = it }
        }
        if (settings.vodGroupOrder.isNotEmpty()) {
            out[KEY_VOD_ORDER] = keepIfSame(
                shadow, KEY_VOD_ORDER,
                strEntry(JsonArray(settings.vodGroupOrder.map(::JsonPrimitive)).toString()),
            )
        } else {
            shadow?.get(KEY_VOD_ORDER)?.let { out[KEY_VOD_ORDER] = it }
        }
        if (settings.vodGroupNames.isNotEmpty()) {
            val names = LinkedHashMap<String, JsonElement>()
            settings.vodGroupNames.forEach { (id, name) -> names[id] = JsonPrimitive(name) }
            out[KEY_VOD_NAMES] = keepIfSame(shadow, KEY_VOD_NAMES, strEntry(JsonObject(names).toString()))
        } else {
            shadow?.get(KEY_VOD_NAMES)?.let { out[KEY_VOD_NAMES] = it }
        }
        if (settings.vodGroupSorts.isNotEmpty()) {
            val sorts = LinkedHashMap<String, JsonElement>()
            settings.vodGroupSorts.forEach { (id, sort) -> sorts[id] = JsonPrimitive(sort) }
            out[KEY_VOD_SORTS] = keepIfSame(shadow, KEY_VOD_SORTS, strEntry(JsonObject(sorts).toString()))
        } else {
            shadow?.get(KEY_VOD_SORTS)?.let { out[KEY_VOD_SORTS] = it }
        }
        // The default sort rides along as the TVs' "vod_default_sort" too (its values are the same).
        out[KEY_VOD_DEFAULT_SORT] = keepIfSame(shadow, KEY_VOD_DEFAULT_SORT, strEntry(settings.vodDefaultSort))

        // Favourites in the TVs' form (the first profile's list). A computer that never had a list
        // passes the shared one through; only one emptied on purpose clears the TVs' favourites.
        val tvFavorites = IptvTvFavorites.load(1)
        if (tvFavorites.isNotEmpty() || IptvTvFavorites.isSaved(1)) {
            out[KEY_FAVORITES] = keepIfSame(shadow, KEY_FAVORITES, strEntry(JsonArray(tvFavorites.map(::JsonPrimitive)).toString()))
        } else {
            shadow?.get(KEY_FAVORITES)?.let { out[KEY_FAVORITES] = it }
        }

        // The other profiles' lists, under the TVs' names for them ("favorites_p2").
        IptvFavoriteLists.savedProfiles().forEach { profile ->
            val key = "${KEY_FAVORITES}_p$profile"
            val list = JsonArray(IptvTvFavorites.load(profile).map(::JsonPrimitive))
            out[key] = keepIfSame(shadow, key, strEntry(list.toString()))
        }

        // Liked Songs and Music playlists (shared with the TV app's Music library).
        out.putAll(LiveTvMusicSync.export(shadow))

        // Desktop-only: the whole settings file (minus what's per device) and favourites.
        val desktopSettings = JsonObject(IptvSettingsStore.toJson(settings) - PER_DEVICE_SETTINGS)
        out[KEY_DESKTOP_SETTINGS] = keepIfSame(shadow, KEY_DESKTOP_SETTINGS, strEntry(desktopSettings.toString()))
        out[KEY_DESKTOP_FAVORITES] = keepIfSame(
            shadow, KEY_DESKTOP_FAVORITES,
            strEntry(JsonArray(IptvFavoritesStore.load(1).sorted().map(::JsonPrimitive)).toString()),
        )
        return JsonObject(out)
    }

    /** Whether a shared copy has any playlist or guide in it (an empty copy never empties a device). */
    fun syncHasSources(data: JsonObject?): Boolean {
        if (data == null) return false
        fun count(key: String) = LiveTvMerge.readSources((data[key] as? JsonObject)?.str("v")).size
        return count(KEY_PLAYLISTS) > 0 || count(KEY_EPGS) > 0 || LiveTvMusicSync.hasMusic(data) || com.nuvio.app.core.sync.SharedAccounts.any(data)
    }

    // ------------------------------------------------------------------ import

    /** Writes a shared copy here. Returns true when something on this desktop changed. */
    fun importFromSync(saved: JsonObject): Boolean {
        val data = com.nuvio.app.core.sync.SharedSources.of(saved)
        var changed = com.nuvio.app.core.sync.SharedAccounts.import(data)
        applying = true
        try {
            val playlists = LiveTvMerge.readSources((data[KEY_PLAYLISTS] as? JsonObject)?.str("v"))
            val epgs = LiveTvMerge.readSources((data[KEY_EPGS] as? JsonObject)?.str("v"))

            // Playlists (switched-off ones stay on the TVs only).
            val current = IptvSourceStore.load().associateBy { it.id }
            val fromPlaylists = playlists.values.filter { loadableHere(it) || switchedOffAddonList(it) }.mapNotNull { o ->
                val id = o.str("id") ?: return@mapNotNull null
                val xtream = o.str("xtreamServer").orEmpty()
                val guide = epgs[sourceGuideId(id)]?.takeIf { it.bool("enabled", true) }?.str("url").orEmpty()
                // The TV writes add-on lists as "addonCatalog" / "addonType" (its address is "url").
                val addonCatalog = o.str("addonCatalog").orEmpty().ifBlank { o.str("addonCatalogId").orEmpty() }
                val addonType = o.str("addonType").orEmpty().ifBlank { o.str("addonCatalogType").orEmpty() }
                val isAddon = addonCatalog.isNotBlank() || o.str("sourceType").equals("addon", true)
                val portal = o["stalkerConfig"] as? JsonObject
                IptvSource(
                    id = id,
                    name = o.str("name").orEmpty().ifBlank { current[id]?.name ?: "Playlist" },
                    url = when {
                        portal != null -> portal.str("portalUrl").orEmpty()
                        xtream.isNotBlank() -> xtream
                        else -> o.str("url").orEmpty()
                    },
                    epgUrl = guide,
                    kind = when {
                        portal != null -> "stalker"
                        isAddon -> "addon"
                        xtream.isNotBlank() -> "xtream"
                        else -> "m3u"
                    },
                    username = if (portal != null) portal.str("mac").orEmpty() else if (xtream.isNotBlank()) o.str("xtreamUsername").orEmpty() else "",
                    password = if (xtream.isNotBlank()) o.str("xtreamPassword").orEmpty() else "",
                    catalogId = if (isAddon) addonCatalog else "",
                    catalogType = if (isAddon) addonType else "",
                    // A switched-off add-on list stays here switched off, the same as on the TV.
                    enabled = o.bool("enabled", true),
                    enabledAt = ((o["enabledAt"] as? JsonPrimitive)?.longOrNull ?: 0L).coerceAtLeast(0L),
                )
            }.filter { it.url.isNotBlank() }
            // Add-on lists come in as playlists above; the TV's old "addon_channels" list is not read.
            val sources = fromPlaylists
            if (sources != IptvSourceStore.load()) {
                IptvSourceStore.save(sources)
                changed = true
            }

            // Guides that aren't a playlist's own.
            val guides = epgs.values
                .filter { !it.str("id").orEmpty().startsWith(SOURCE_GUIDE_PREFIX) }
                .mapNotNull { o ->
                    val id = o.str("id") ?: return@mapNotNull null
                    val url = o.str("url").orEmpty().ifBlank { return@mapNotNull null }
                    // A guide read from a file only exists on the device that added it.
                    if (isLocalOnly(url)) return@mapNotNull null
                    IptvGuideSource(id, o.str("name").orEmpty().ifBlank { "Guide" }, url, o.bool("enabled", true))
                }
            if (guides != IptvGuideSourceStore.load()) {
                IptvGuideSourceStore.save(guides)
                changed = true
            }

            // Settings: the desktop's own copy, then whatever the TVs set under their names.
            val local = IptvSettingsStore.load()
            var settings = (data[KEY_DESKTOP_SETTINGS] as? JsonObject)?.str("v")?.let(LiveTvMerge::parse)
                ?.let { IptvSettingsStore.parse(it) }
                ?.copy(lastChannelKey = local.lastChannelKey, recentChannelKeys = local.recentChannelKeys)
                ?: local
            BOOL_KEYS.forEach { (key, _) ->
                (data[key] as? JsonObject)?.get("v")?.jsonPrimitive?.booleanOrNull?.let { settings = setBool(settings, key, it) }
            }
            INT_KEYS.forEach { (key, _) ->
                (data[key] as? JsonObject)?.get("v")?.jsonPrimitive?.intOrNull?.let { settings = setInt(settings, key, it) }
            }
            (data[KEY_HIDDEN_GROUPS] as? JsonObject)?.get("v")?.let { v ->
                groupTitles(stringsOf(v)).takeIf { it.isNotEmpty() }?.let { settings = settings.copy(hiddenGroups = it) }
            }
            (data[KEY_GROUP_ORDER] as? JsonObject)?.str("v")?.let { raw ->
                runCatching { json.parseToJsonElement(raw) }.getOrNull()
                    ?.let { groupTitles(stringsOf(it)) }?.takeIf { it.isNotEmpty() }
                    ?.let { settings = settings.copy(customGroupOrder = it) }
            }
            (data[KEY_GROUP_NAMES] as? JsonObject)?.str("v")?.let { raw ->
                runCatching { json.parseToJsonElement(raw).jsonObject }.getOrNull()?.let { names ->
                    val byTitle = LinkedHashMap<String, String>()
                    names.forEach { (id, v) ->
                        val name = (v as? JsonPrimitive)?.contentOrNull
                        val title = titleOf(id)
                        if (!name.isNullOrBlank() && title.isNotBlank()) byTitle[title] = name
                    }
                    if (byTitle != settings.groupNames) settings = settings.copy(groupNames = byTitle)
                }
            }
            // On Demand groups under the TVs' names (exact ids here, so even an empty choice —
            // a reset there — is applied as it stands).
            (data[KEY_VOD_HIDDEN] as? JsonObject)?.get("v")?.let { v ->
                if (v is JsonArray) settings = settings.copy(vodHiddenCategories = stringsOf(v))
            }
            (data[KEY_VOD_ORDER] as? JsonObject)?.str("v")?.let { raw ->
                runCatching { json.parseToJsonElement(raw) }.getOrNull()
                    ?.let { settings = settings.copy(vodGroupOrder = stringsOf(it)) }
            }
            (data[KEY_VOD_NAMES] as? JsonObject)?.str("v")?.let { raw ->
                runCatching { json.parseToJsonElement(raw).jsonObject }.getOrNull()
                    ?.let { names ->
                        val map = LinkedHashMap<String, String>()
                        names.forEach { (id, v) ->
                            (v as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }?.let { map[id] = it }
                        }
                        settings = settings.copy(vodGroupNames = map)
                    }
            }
            (data[KEY_VOD_SORTS] as? JsonObject)?.str("v")?.let { raw ->
                runCatching { json.parseToJsonElement(raw).jsonObject }.getOrNull()
                    ?.let { sorts ->
                        val map = LinkedHashMap<String, String>()
                        sorts.forEach { (id, v) ->
                            (v as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }?.let { map[id] = it }
                        }
                        settings = settings.copy(vodGroupSorts = map)
                    }
            }
            (data[KEY_VOD_DEFAULT_SORT] as? JsonObject)?.str("v")?.takeIf { it.isNotBlank() }
                ?.let { settings = settings.copy(vodDefaultSort = it) }

            if (settings != local) {
                IptvSettingsStore.save(settings)
                changed = true
            }

            (data[KEY_FAVORITES] as? JsonObject)?.str("v")?.let { raw ->
                val list = runCatching { stringsOf(json.parseToJsonElement(raw)) }.getOrNull()
                if (list != null && list.isNotEmpty() && list != IptvTvFavorites.load(1)) {
                    IptvTvFavorites.save(list, 1)
                    changed = true
                }
            }
            data.forEach { (key, entry) ->
                val profile = OTHER_FAVORITES.matchEntire(key)?.groupValues?.get(1)?.toIntOrNull()?.takeIf { it > 1 } ?: return@forEach
                val list = (entry as? JsonObject)?.str("v")
                    ?.let { raw -> runCatching { stringsOf(json.parseToJsonElement(raw)) }.getOrNull() }.orEmpty()
                if (list.isNotEmpty() && (profile !in IptvFavoriteLists.savedProfiles() || list != IptvTvFavorites.load(profile))) {
                    IptvTvFavorites.save(list, profile)
                    changed = true
                }
            }
            (data[KEY_DESKTOP_FAVORITES] as? JsonObject)?.str("v")?.let { raw ->
                val favorites = runCatching { stringsOf(json.parseToJsonElement(raw)).toSet() }.getOrNull()
                if (favorites != null && favorites != IptvFavoritesStore.load(1)) {
                    IptvFavoritesStore.save(favorites, 1)
                    changed = true
                }
            }

            if (LiveTvMusicSync.import(data)) changed = true

            writeShadow(data)
            if (changed) appliedCount++
        } finally {
            applying = false
        }
        // Outside "applying": the extra copies are removed as a change made here, so the next save
        // takes them off the other devices too.
        if (collapseDuplicates()) {
            appliedCount++
            changed = true
        }
        return changed
    }

    /**
     * The same playlist (same address and login) kept twice under different ids, which happens
     * when two devices each added it and their setups were combined. Keeps one: the copy the
     * shared setup's other settings refer to (the TVs' favourites, groups, channel names), and
     * points this computer's favourites, channel order and recent channels at it. Returns true
     * when anything was removed.
     *
     * Add-on lists are the same by add-on address, type and catalog (IptvLoader.sameSourceKey), as
     * on the TV and phone, and the copy with the shared "addon_<hash>" id is kept. Every copy is this
     * computer's own here, so the kept list keeps its own on/off value.
     */
    fun collapseDuplicates(): Boolean = synchronized(this) {
        val sources = IptvSourceStore.load()
        val groups = sources.groupBy(com.nuvio.app.features.iptv.IptvLoader::sameSourceKey).values.filter { it.size > 1 }
        if (groups.isEmpty()) return@synchronized false
        val shadowText = readShadow()?.filterKeys { it !in setOf(KEY_PLAYLISTS, KEY_EPGS) && !it.startsWith(DESKTOP_PREFIX) }?.toString().orEmpty()
        fun references(id: String) = Regex(Regex.escape(id)).findAll(shadowText).count()
        fun sharedAddonId(s: IptvSource) =
            s.kind == "addon" && s.id == IptvAddonChannels.sourceId(s.url, s.catalogId, s.catalogType)
        val remap = HashMap<String, String>()
        val replacement = HashMap<String, IptvSource>()
        groups.forEach { same ->
            val keep = same.firstOrNull(::sharedAddonId)
                ?: same.withIndex().maxWith(compareBy<IndexedValue<IptvSource>>({ references(it.value.id) }, { -it.index })).value
            val guide = keep.epgUrl.ifBlank { same.firstOrNull { it.epgUrl.isNotBlank() }?.epgUrl.orEmpty() }
            replacement[keep.id] = keep.copy(epgUrl = guide)
            same.filter { it.id != keep.id }.forEach { remap[it.id] = keep.id }
        }
        // Keep each playlist where its first copy was.
        val seen = HashSet<String>()
        val next = sources.mapNotNull { s ->
            val id = remap[s.id] ?: s.id
            if (!seen.add(id)) null else replacement[id] ?: sources.first { it.id == id }
        }
        fun moved(key: String): String {
            val colon = key.indexOf(':')
            if (colon <= 0) return key
            val target = remap[key.substring(0, colon)] ?: return key
            return target + key.substring(colon)
        }
        IptvSourceStore.save(next)
        (IptvFavoriteLists.savedProfiles() + 1).forEach { profile ->
            IptvFavoritesStore.save(IptvFavoritesStore.load(profile).map(::moved).toSet(), profile)
        }
        val settings = IptvSettingsStore.load()
        IptvSettingsStore.save(
            settings.copy(
                customChannelOrder = settings.customChannelOrder.mapValues { (_, keys) -> keys.map(::moved).distinct() },
                recentChannelKeys = settings.recentChannelKeys.map(::moved).distinct(),
                lastChannelKey = moved(settings.lastChannelKey),
            ),
        )
        // Guides added twice (same address).
        val guides = IptvGuideSourceStore.load()
        val distinctGuides = guides.distinctBy { it.url.trim().trimEnd('/').lowercase() }
        if (distinctGuides.size != guides.size) IptvGuideSourceStore.save(distinctGuides)
        true
    }

    /** A profile's favourites in the last shared copy. */
    fun sharedFavorites(profile: Int = 1): List<String> =
        (readShadow()?.get(if (profile <= 1) KEY_FAVORITES else "${KEY_FAVORITES}_p$profile") as? JsonObject)?.str("v")
            ?.let { raw -> runCatching { stringsOf(json.parseToJsonElement(raw)) }.getOrNull() }
            .orEmpty()

    /** Remembers the shared copy this desktop now matches (TV-only settings are kept from it). */
    fun rememberShared(data: JsonObject) = writeShadow(data)

    // ------------------------------------------------------------------ helpers

    private fun playlistEntry(s: IptvSource, shared: JsonObject?): JsonObject {
        val out = LinkedHashMap<String, JsonElement>(shared ?: DEFAULT_PLAYLIST)
        val xtream = s.kind.equals("xtream", true)
        out["id"] = JsonPrimitive(s.id)
        out["name"] = JsonPrimitive(s.name)
        if (xtream) {
            out["xtreamServer"] = JsonPrimitive(s.url)
            out["xtreamUsername"] = JsonPrimitive(s.username)
            out["xtreamPassword"] = JsonPrimitive(s.password)
            if (shared == null) out["url"] = JsonPrimitive("")
        } else {
            // An add-on's address is written the TV's way: its manifest address without "/manifest.json".
            out["url"] = JsonPrimitive(if (s.kind == "addon") IptvAddonChannels.addonBaseUrl(s.url) else s.url)
            out["xtreamServer"] = JsonPrimitive("")
            out["xtreamUsername"] = JsonPrimitive("")
            out["xtreamPassword"] = JsonPrimitive("")
        }
        // A portal, as the TV keeps it; what only the TV knows about it (serial number…) stays.
        if (s.kind == "stalker") {
            out["url"] = JsonPrimitive("")
            out["sourceType"] = JsonPrimitive("stalker")
            out["stalkerConfig"] = JsonObject(
                (shared?.get("stalkerConfig") as? JsonObject).orEmpty() +
                    mapOf("portalUrl" to JsonPrimitive(s.url), "mac" to JsonPrimitive(IptvStalker.cleanMac(s.username) ?: s.username)),
            )
        } else if (shared?.containsKey("stalkerConfig") == true) {
            out.remove("stalkerConfig")
            out["sourceType"] = JsonPrimitive("")
        }
        // An add-on channel list keeps its kind, so the TV reads it as an add-on list ("addon" type).
        if (s.kind == "addon") {
            out["sourceType"] = JsonPrimitive("addon")
            // A source whose catalog is not known here keeps the TV's own value rather than blanking it.
            out["addonCatalog"] = JsonPrimitive(s.catalogId.ifBlank { shared?.str("addonCatalog").orEmpty() })
            // The catalog's type ("sport", "tv"…) as the TV writes it. A source that came in without one
            // takes the type it had on the TV, else the type its installed add-on lists. The TV matches
            // add-on lists by the lower-case type, and reads a blank one as "tv".
            val type = s.catalogType.ifBlank { shared?.str("addonType").orEmpty() }
                .ifBlank { installedCatalogType(s.url, s.catalogId) }
            out["addonType"] = JsonPrimitive(IptvAddonChannels.liveType(type))
        } else if (shared?.str("sourceType").equals("addon", true)) {
            out["sourceType"] = JsonPrimitive("")
        }
        out.remove("addonCatalogId")
        out.remove("addonCatalogType")
        out["enabled"] = JsonPrimitive(s.enabled)
        // When its on/off last changed (a toggle here records the current time; the most recent change
        // wins across devices). 0 (unknown) keeps the shared entry's own value (never written over with 0).
        if (s.enabledAt > 0L) out["enabledAt"] = JsonPrimitive(s.enabledAt)
        return JsonObject(out)
    }

    /** The catalog's type as its installed add-on lists it, or "" when that add-on isn't loaded here. */
    private fun installedCatalogType(base: String, catalogId: String): String =
        IptvAddonChannels.availableCatalogs()
            .firstOrNull { it.catalogId == catalogId && IptvAddonChannels.sameAddon(it.manifestUrl, base) }
            ?.catalogType.orEmpty()

    private fun guideEntry(id: String, name: String, url: String, enabled: Boolean, shared: JsonObject?): JsonObject {
        val out = LinkedHashMap<String, JsonElement>(shared ?: DEFAULT_GUIDE)
        out["id"] = JsonPrimitive(id)
        out["name"] = JsonPrimitive(shared?.str("name")?.takeIf { it.isNotBlank() } ?: name)
        out["url"] = JsonPrimitive(url)
        out["enabled"] = JsonPrimitive(enabled)
        return JsonObject(out)
    }

    /**
     * Desktop group titles as the TV's group ids: the TV writes "playlist::Title" when it has
     * more than one playlist. Ids the shared copy already had for a title are kept as they were.
     */
    private fun tvGroupIds(titles: List<String>, shared: JsonElement?, sources: List<IptvSource>): List<String> {
        val sharedIds = shared?.let { e ->
            val v = (e as? JsonObject)?.get("v") ?: return@let emptyList()
            when (v) {
                is JsonArray -> stringsOf(v)
                is JsonPrimitive -> v.contentOrNull?.let { runCatching { stringsOf(json.parseToJsonElement(it)) }.getOrNull() }.orEmpty()
                else -> emptyList()
            }
        }.orEmpty()
        val byTitle = sharedIds.groupBy(::titleOf)
        // The same rule as the phone and TV: the playlist's id is added only when more than one IPTV playlist is on.
        // Add-on lists don't count, and get no category ids of their own here.
        val fileSources = sources.filter { it.kind != "addon" && it.enabled }
        return titles.flatMap { title ->
            byTitle[title] ?: if (fileSources.size > 1) fileSources.map { "${it.id}::$title" } else listOf(title)
        }.distinct()
    }

    private fun groupTitles(ids: List<String>) = ids.map(::titleOf).filter { it.isNotBlank() }.distinct()

    private fun titleOf(id: String) = id.substringAfter("::", id)

    private fun stringsOf(e: JsonElement): List<String> =
        runCatching { e.jsonArray.mapNotNull { it.jsonPrimitive.contentOrNull } }.getOrDefault(emptyList())

    private fun typed(t: String, v: JsonElement) = JsonObject(linkedMapOf("t" to JsonPrimitive(t), "v" to v))
    private fun strEntry(v: String) = typed("str", JsonPrimitive(v))

    /**
     * The shared copy's own value when it means the same: the TV writes JSON slightly differently
     * (escaping, field order), and a re-written but equal value would look like a change.
     */
    private fun keepIfSame(shadow: JsonObject?, key: String, fresh: JsonObject): JsonElement {
        val old = shadow?.get(key) as? JsonObject ?: return fresh
        if (old.toString() == fresh.toString()) return old
        if (old.str("t") != fresh.str("t")) return fresh
        val a = old["v"]
        val b = fresh["v"]
        val same = when {
            a is JsonPrimitive && b is JsonPrimitive && a.isString && b.isString ->
                a.content == b.content || runCatching { json.parseToJsonElement(a.content) == json.parseToJsonElement(b.content) }.getOrDefault(false)
            a is JsonArray && b is JsonArray -> stringsOf(a).toSet() == stringsOf(b).toSet()
            else -> a?.toString() == b?.toString()
        }
        return if (same) old else fresh
    }

    /**
     * A TV playlist this computer can load: switched on, and an M3U address, an Xtream login or an
     * add-on channel list (the TV's "addon" type, which the desktop reads as a catalog source).
     */
    /**
     * A switched-off add-on list on the TV. The TV keeps it (with its enabled flag off), so this computer
     * keeps it too, switched off, and turning it on here switches the same list on.
     */
    private fun switchedOffAddonList(o: JsonObject): Boolean {
        if (o.bool("enabled", true)) return false
        val isAddon = o.str("sourceType").equals("addon", true) || o.str("addonCatalog").orEmpty().isNotBlank()
        return isAddon && o.str("url").orEmpty().isNotBlank() && !isLocalOnly(o.str("url").orEmpty())
    }

    private fun loadableHere(o: JsonObject): Boolean {
        if (!o.bool("enabled", true)) return false
        val type = o.str("sourceType").orEmpty()
        if (type.isNotBlank() && !type.equals("m3u", true) && !type.equals("xtream", true) &&
            !type.equals("addon", true) && !type.equals("stalker", true)
        ) return false
        if ((o["stalkerConfig"] as? JsonObject)?.str("portalUrl").orEmpty().isNotBlank()) return true
        if (isLocalOnly(o.str("url").orEmpty())) return false
        return o.str("url").orEmpty().isNotBlank() || o.str("xtreamServer").orEmpty().isNotBlank()
    }

    /**
     * A playlist read from a file on one computer.
     *
     * Its path only exists there, so sending it would put an entry on every other device that can
     * never load. These stay on the device that added them; the file's contents are not uploaded
     * either, because a single M3U easily exceeds the 1 MB sync budget on its own.
     */
    internal fun isLocalOnly(url: String): Boolean =
        url.trim().startsWith("file:", ignoreCase = true)

    private fun JsonObject.bool(key: String, default: Boolean): Boolean =
        (this[key] as? JsonPrimitive)?.booleanOrNull ?: default

    private fun shadowFile() = IptvSourceStore.dataDir().resolve("livetv-sync-shared.json")

    private fun readShadow(): JsonObject? = runCatching {
        val f = shadowFile()
        if (!Files.isRegularFile(f)) null else LiveTvMerge.parse(Files.readString(f))
    }.getOrNull()

    private fun writeShadow(data: JsonObject) {
        runCatching {
            val f = shadowFile()
            Files.createDirectories(f.parent)
            Files.writeString(f, data.toString())
            IptvSourceStore.setOwnerOnly(f)
        }
    }

    private fun setBool(s: IptvSettings, key: String, v: Boolean): IptvSettings = when (key) {
        "show_channel_names" -> s.copy(showChannelNames = v)
        "show_channel_numbers" -> s.copy(showChannelNumbers = v)
        "show_channel_logos" -> s.copy(showChannelLogos = v)
        "show_quality_badges" -> s.copy(showQualityBadges = v)
        "mark_playing_channel" -> s.copy(outlinePlayingChannel = v)
        "compact_rows" -> s.copy(compactRows = v)
        "show_favorites_group" -> s.copy(showFavoritesGroup = v)
        "show_group_counts" -> s.copy(showGroupCounts = v)
        "show_program_details" -> s.copy(showProgramDetails = v)
        "show_program_times" -> s.copy(showProgramTimes = v)
        "show_now_line" -> s.copy(showNowLine = v)
        "clock_24h" -> s.copy(use24HourClock = v)
        "auto_reconnect" -> s.copy(autoReconnect = v)
        "show_recent_group" -> s.copy(showRecentGroup = v)
        "show_all_group" -> s.copy(showAllGroup = v)
        "sequential_numbers" -> s.copy(sequentialNumbers = v)
        "clean_group_names" -> s.copy(cleanGroupNames = v)
        "vod_merge_duplicates" -> s.copy(vodMergeDuplicates = v)
        else -> s
    }

    private fun setInt(s: IptvSettings, key: String, v: Int): IptvSettings = when (key) {
        "epg_offset_minutes" -> s.copy(epgOffsetMinutes = v)
        "epg_past_hours" -> s.copy(epgPastHours = v)
        "epg_future_days" -> s.copy(epgFutureDays = v)
        "playlist_refresh_hours" -> s.copy(playlistRefreshHours = v)
        "record_pre_minutes" -> s.copy(recordPreMinutes = v)
        "record_post_minutes" -> s.copy(recordPostMinutes = v)
        else -> s
    }

    private val BOOL_KEYS: List<Pair<String, (IptvSettings) -> Boolean>> = listOf(
        "show_channel_names" to { it.showChannelNames },
        "show_channel_numbers" to { it.showChannelNumbers },
        "show_channel_logos" to { it.showChannelLogos },
        "show_quality_badges" to { it.showQualityBadges },
        "mark_playing_channel" to { it.outlinePlayingChannel },
        "compact_rows" to { it.compactRows },
        "show_favorites_group" to { it.showFavoritesGroup },
        "show_group_counts" to { it.showGroupCounts },
        "show_program_details" to { it.showProgramDetails },
        "show_program_times" to { it.showProgramTimes },
        "show_now_line" to { it.showNowLine },
        "clock_24h" to { it.use24HourClock },
        "auto_reconnect" to { it.autoReconnect },
        "show_recent_group" to { it.showRecentGroup },
        "show_all_group" to { it.showAllGroup },
        "sequential_numbers" to { it.sequentialNumbers },
        "clean_group_names" to { it.cleanGroupNames },
        "vod_merge_duplicates" to { it.vodMergeDuplicates },
    )

    private val INT_KEYS: List<Pair<String, (IptvSettings) -> Int>> = listOf(
        "epg_offset_minutes" to { it.epgOffsetMinutes },
        "epg_past_hours" to { it.epgPastHours },
        "epg_future_days" to { it.epgFutureDays },
        "playlist_refresh_hours" to { it.playlistRefreshHours },
        "record_pre_minutes" to { it.recordPreMinutes },
        "record_post_minutes" to { it.recordPostMinutes },
    )

    private const val KEY_PLAYLISTS = "playlists"
    private const val KEY_EPGS = "epg_sources"
    private const val KEY_ADDON_CHANNELS = "addon_channels"
    private const val KEY_HIDDEN_GROUPS = "hidden_groups"
    private const val KEY_GROUP_ORDER = "group_order"
    private const val KEY_GROUP_NAMES = "group_names"
    private const val KEY_FAVORITES = "favorites"
    private val OTHER_FAVORITES = Regex("""favorites_p(\d+)""")
    private const val KEY_VOD_HIDDEN = "vod_hidden_categories"
    private const val KEY_VOD_ORDER = "vod_group_order"
    private const val KEY_VOD_NAMES = "vod_group_names"
    private const val KEY_VOD_SORTS = "vod_sorts"
    private const val KEY_VOD_DEFAULT_SORT = "vod_default_sort"
    private const val DESKTOP_PREFIX = "desktop_"
    private const val KEY_DESKTOP_SETTINGS = "desktop_settings"
    private const val KEY_DESKTOP_FAVORITES = "desktop_favorites"
    private const val SOURCE_GUIDE_PREFIX = "src-epg:"
    private val PER_DEVICE_SETTINGS = setOf(
        "last_channel", "recent_channels", "country_guides", "show_live_info", "show_live_guide", "channel_list_size",
    )

    private val MAPPED_KEYS: Set<String> =
        setOf(KEY_PLAYLISTS, KEY_EPGS, KEY_ADDON_CHANNELS, KEY_HIDDEN_GROUPS, KEY_GROUP_ORDER, KEY_GROUP_NAMES, KEY_FAVORITES, KEY_VOD_HIDDEN, KEY_VOD_ORDER, KEY_VOD_NAMES, KEY_VOD_SORTS, KEY_VOD_DEFAULT_SORT) + BOOL_KEYS.map { it.first } + INT_KEYS.map { it.first } +
            LiveTvMusicSync.KEYS

    private val DEFAULT_PLAYLIST: Map<String, JsonElement> = linkedMapOf(
        "id" to JsonPrimitive(""), "name" to JsonPrimitive(""), "url" to JsonPrimitive(""),
        "enabled" to JsonPrimitive(true), "userAgent" to JsonPrimitive(""), "useEmbeddedEpg" to JsonPrimitive(true),
        "xtreamServer" to JsonPrimitive(""), "xtreamUsername" to JsonPrimitive(""), "xtreamPassword" to JsonPrimitive(""),
        "lastUpdatedMs" to JsonPrimitive(0), "lastError" to JsonPrimitive(""), "channelCount" to JsonPrimitive(0),
        "importVod" to JsonPrimitive(false), "importLive" to JsonPrimitive(true), "streamFormat" to JsonPrimitive("auto"),
        "serverTimezone" to JsonPrimitive(""), "catchupNoHlsSince" to JsonPrimitive(0), "logoSource" to JsonPrimitive("playlist"),
    )

    private val DEFAULT_GUIDE: Map<String, JsonElement> = linkedMapOf(
        "id" to JsonPrimitive(""), "name" to JsonPrimitive(""), "url" to JsonPrimitive(""),
        "enabled" to JsonPrimitive(true), "lastUpdatedMs" to JsonPrimitive(0), "lastError" to JsonPrimitive(""),
        "programCount" to JsonPrimitive(0),
    )
}
