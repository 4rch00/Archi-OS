package com.nuvio.app.music

import android.content.Context
import com.nuvio.app.music.engine.data.Http
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.security.KeyFactory
import java.security.MessageDigest
import java.security.Signature
import java.security.spec.X509EncodedKeySpec

// ---------------------------------------------------------------------------------------------------------------
// Catalog types. The store screens build on these and on [MusicModuleCatalogs]; nothing here installs anything.
// ---------------------------------------------------------------------------------------------------------------

/** What a store source's file is: a module catalog (`{"modules":[...]}`) or a signed essentials list. */
@Serializable
enum class MusicModuleCatalogFormat { CATALOG, ESSENTIALS }

/** One place the store reads modules from. Built-in sources can be switched off but never edited or removed. */
@Serializable
data class MusicModuleCatalogSource(
    val id: String,
    val name: String,
    val url: String,
    val format: MusicModuleCatalogFormat = MusicModuleCatalogFormat.CATALOG,
    val builtIn: Boolean = false,
    val enabled: Boolean = true,
)

/** Whether a store entry can be used in this version of Nuvio. */
enum class MusicModuleCompatibility { WORKS_NOW, NEEDS_NEWER_APP }

/** One module a catalog lists, in Mochy's catalog shape plus a few optional fields. */
data class MusicModuleCatalogEntry(
    val sourceId: String,
    val name: String,
    val description: String,
    /** The module's link: what Add installs (a GitHub project or release, or an https zip). */
    val url: String,
    /** Mochy's feature names as written (`audio`, `lyrics`, `look`, `metadata`, `effects`, `integration`). */
    val adds: List<String>,
    /** [adds] (or a declared `kinds` list) as Nuvio kinds. */
    val kinds: List<String>,
    val author: String?,
    /** An https picture link, or null. */
    val icon: String?,
    /** Optional: the module's id, so an installed copy can be matched and checked for updates. */
    val id: String?,
    /** Optional: the version the catalog offers. */
    val version: String?,
    /** One of [MusicModuleCategories.ALL]. */
    val category: String,
    val flairs: List<String>,
    val compatibility: MusicModuleCompatibility,
)

/** One essential pack from a signed essentials list. Always a GitHub release, optionally pinned by sha-256. */
data class MusicModuleEssential(
    val sourceId: String,
    val id: String,
    val name: String,
    val author: String,
    val description: String,
    val version: String?,
    val icon: String?,
    val link: String,
    val sha256: String?,
    val kinds: List<String>,
    val compatibility: MusicModuleCompatibility,
)

/** What one source currently offers, from the network or from the last good copy on disk. */
data class MusicModuleCatalogSnapshot(
    val source: MusicModuleCatalogSource,
    val entries: List<MusicModuleCatalogEntry> = emptyList(),
    val essentials: List<MusicModuleEssential> = emptyList(),
    /** When the shown copy was fetched; null when there has never been one. */
    val fetchedAt: Long? = null,
    /** True when what is shown came from the disk copy, not a fetch just now. */
    val fromCache: Boolean = false,
    /** Why the last fetch failed, when it did. */
    val problem: MusicModuleProblem? = null,
)

/** Pure reading of catalog and essentials files. */
internal object MusicModuleCatalogParser {
    const val MAX_CATALOG_BYTES = 1024 * 1024
    const val MAX_ESSENTIALS_BYTES = 64 * 1024
    const val MAX_ENTRIES = 500
    const val MAX_ESSENTIALS = 20
    const val ESSENTIALS_FORMAT = "mochy-essentials"

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    fun compatibility(kinds: List<String>, supported: Set<String>, minAppVersion: String? = null, appVersion: String? = null): MusicModuleCompatibility {
        val versionFits = appVersion == null || MusicModuleVersions.satisfies(appVersion, minAppVersion)
        return if (kinds.isNotEmpty() && kinds.all { it in supported } && kinds.none(MusicModuleKinds::isCode) && versionFits) {
            MusicModuleCompatibility.WORKS_NOW
        } else {
            MusicModuleCompatibility.NEEDS_NEWER_APP
        }
    }

    /** The entries of a catalog file, or null when it is not a catalog at all. Bad entries are dropped. */
    fun parseCatalog(text: String, sourceId: String, supported: Set<String>, appVersion: String? = null): List<MusicModuleCatalogEntry>? {
        if (text.length > MAX_CATALOG_BYTES) return null
        val root = runCatching { json.parseToJsonElement(text.removePrefix("﻿")) }.getOrNull() as? JsonObject ?: return null
        // the community catalog on GitHub lists "entries" with release files, not "modules" with links
        if (root["modules"] == null && root["entries"] is JsonArray) {
            return parseCommunityEntries(root["entries"] as JsonArray, sourceId, supported, appVersion)
        }
        val modules = root["modules"] as? JsonArray ?: return null
        return modules.asSequence().mapNotNull { element ->
            val item = element as? JsonObject ?: return@mapNotNull null
            val url = item["url"].text()?.takeIf(::isHttpsLink) ?: return@mapNotNull null
            val adds = item["adds"].names().map { it.lowercase() }.distinct()
            val declared = item["kinds"].names().mapNotNull(MusicModuleKinds::normalize)
            val kinds = (declared.ifEmpty { adds.mapNotNull(MusicModuleKinds::fromFeature) }).distinct()
            val minApp = item["minAppVersion"].text()
            MusicModuleCatalogEntry(
                sourceId = sourceId,
                name = (item["name"].text() ?: url).take(MusicModuleManifestParser.MAX_NAME),
                description = item["description"].text()?.take(MusicModuleManifestParser.MAX_DESCRIPTION).orEmpty(),
                url = url,
                adds = adds,
                kinds = kinds,
                author = item["author"].text()?.take(MusicModuleManifestParser.MAX_NAME),
                icon = item["icon"].text()?.takeIf(::isHttpsLink),
                id = item["id"].text()?.let(MusicModuleSecurity::sanitizeId),
                version = item["version"].text()?.take(40),
                category = MusicModuleCategories.parse(item["category"].text()) ?: MusicModuleCategories.fromKinds(kinds),
                flairs = item["flairs"].names().filter { it.length <= 24 }.distinct().take(3),
                compatibility = compatibility(kinds, supported, minApp, appVersion),
            )
        }.distinctBy { it.url }.take(MAX_ENTRIES).toList()
    }

    /**
     * The entries of a community catalog (a GitHub-hosted list of module repositories). An entry counts when it is
     * marked available and has a zip among its release files; the first zip is what installs.
     */
    private fun parseCommunityEntries(
        entries: JsonArray,
        sourceId: String,
        supported: Set<String>,
        appVersion: String?,
    ): List<MusicModuleCatalogEntry> = entries.asSequence().mapNotNull { element ->
        val item = element as? JsonObject ?: return@mapNotNull null
        if (item["available"].text() == "false") return@mapNotNull null
        val assets = item["assets"] as? JsonArray ?: return@mapNotNull null
        val zip = assets.asSequence()
            .mapNotNull { it as? JsonObject }
            .filter { a -> a["format"].text().equals("zip", ignoreCase = true) || a["name"].text()?.endsWith(".zip", ignoreCase = true) == true }
            .mapNotNull { a -> a["url"].text()?.takeIf(::isHttpsLink) }
            .firstOrNull() ?: return@mapNotNull null
        val kindWord = item["kind"].text()?.trim()?.lowercase()
        val kinds = listOfNotNull(MusicModuleKinds.fromFeature(kindWord)).distinct()
        MusicModuleCatalogEntry(
            sourceId = sourceId,
            name = (item["name"].text() ?: zip).take(MusicModuleManifestParser.MAX_NAME),
            description = (item["description"].text() ?: item["readme"].text()).orEmpty().take(MusicModuleManifestParser.MAX_DESCRIPTION),
            url = zip,
            adds = listOfNotNull(kindWord),
            kinds = kinds,
            author = item["author"].text()?.take(MusicModuleManifestParser.MAX_NAME),
            icon = item["avatar"].text()?.takeIf(::isHttpsLink),
            id = null,
            version = null,
            category = MusicModuleCategories.fromKinds(kinds),
            flairs = listOfNotNull(kindWord?.takeIf { it.length <= 24 }),
            compatibility = compatibility(kinds, supported, null, appVersion),
        )
    }.distinctBy { it.url }.take(MAX_ENTRIES).toList()

    /**
     * The packs in an essentials list that already passed [verifySignature]. A list in another format reads as
     * empty, and any pack that is not a GitHub release is dropped, as Mochy does.
     */
    fun parseEssentials(bytes: ByteArray, sourceId: String, supported: Set<String>): List<MusicModuleEssential> {
        if (bytes.size > MAX_ESSENTIALS_BYTES) return emptyList()
        val root = runCatching { json.parseToJsonElement(bytes.toString(Charsets.UTF_8)) }.getOrNull() as? JsonObject ?: return emptyList()
        if (root["format"].text() != ESSENTIALS_FORMAT) return emptyList()
        val packs = root["packs"] as? JsonArray ?: return emptyList()
        return packs.mapNotNull { element ->
            val item = element as? JsonObject ?: return@mapNotNull null
            val id = item["id"].text() ?: return@mapNotNull null
            val link = item["link"].text() ?: return@mapNotNull null
            if (MusicModuleGitHub.parse(link) == null) return@mapNotNull null
            val kinds = (item["kinds"].names() + item["adds"].names()).mapNotNull(MusicModuleKinds::fromFeature).distinct()
            MusicModuleEssential(
                sourceId = sourceId,
                id = id.take(MusicModuleSecurity.MAX_ID_LENGTH),
                name = (item["name"].text() ?: id).take(MusicModuleManifestParser.MAX_NAME),
                author = item["author"].text().orEmpty().take(MusicModuleManifestParser.MAX_NAME),
                description = item["description"].text().orEmpty().take(MusicModuleManifestParser.MAX_DESCRIPTION),
                version = item["version"].text()?.take(40),
                icon = item["icon"].text()?.takeIf(::isHttpsLink),
                link = link,
                sha256 = item["sha256"].text()?.lowercase()?.takeIf { it.length == 64 && it.all { c -> c in '0'..'9' || c in 'a'..'f' } },
                kinds = kinds,
                compatibility = compatibility(kinds, supported),
            )
        }.distinctBy { it.id }.take(MAX_ESSENTIALS)
    }

    /** The list's sequence number; a signed list may only be replaced by one with an equal or higher number. */
    fun essentialsSequence(bytes: ByteArray): Int = runCatching {
        (json.parseToJsonElement(bytes.toString(Charsets.UTF_8)) as JsonObject)["sequence"]?.jsonPrimitive?.intOrNull ?: 0
    }.getOrDefault(0)

    /** True when [signature] (base64 DER) is a valid ECDSA P-256 / SHA-256 signature over exactly [bytes]. */
    fun verifySignature(bytes: ByteArray, signature: String, publicKeyBase64: String): Boolean = runCatching {
        val key = KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(base64Decode(publicKeyBase64)))
        Signature.getInstance("SHA256withECDSA").run {
            initVerify(key)
            update(bytes)
            verify(base64Decode(signature.trim()))
        }
    }.getOrDefault(false)

    fun isHttpsLink(link: String): Boolean {
        if (link.length > 2048 || !link.startsWith("https://", ignoreCase = true)) return false
        val host = link.substring(8).substringBefore('/').substringBefore('?').substringBefore('#')
        return host.isNotEmpty() && '@' !in host && host.none { it.isWhitespace() }
    }

    /** Plain base64 (with or without padding and line breaks); throws on anything else. Works on every API level. */
    fun base64Decode(text: String): ByteArray {
        val alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"
        val clean = text.filterNot { it.isWhitespace() }.trimEnd('=')
        val out = java.io.ByteArrayOutputStream(clean.length * 3 / 4)
        var buffer = 0
        var bits = 0
        for (c in clean) {
            val v = alphabet.indexOf(c)
            require(v >= 0) { "not base64" }
            buffer = (buffer shl 6) or v
            bits += 6
            if (bits >= 8) {
                bits -= 8
                out.write((buffer shr bits) and 0xFF)
            }
        }
        return out.toByteArray()
    }
}

// ---------------------------------------------------------------------------------------------------------------
// Store sources: which catalogs are read, the last good copy of each on disk, and lazy refreshes.
// ---------------------------------------------------------------------------------------------------------------

/**
 * The store's sources and what each offers. Opens from the disk copy, so the store works offline; [refresh]
 * fetches off the main thread. Call [init] once (any thread) before using the rest.
 */
object MusicModuleCatalogs {
    /** The built-in store source: a public community list on GitHub that gathers module repositories and their release zips. */
    const val COMMUNITY_CATALOG_ID = "community"
    private const val COMMUNITY_CATALOG_URL = "https://raw.githubusercontent.com/dezzy-music/mochy-module-catalog/main/catalog.json"

    /** The public half of the key Mochy's essentials list is signed with; an unsigned list is ignored. */
    private const val ESSENTIALS_PUBLIC_KEY =
        "MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAEkp5JCrk5Y7NyMHJ0/0monvPD77Q31XSKZJ4qmKew+ucLFLGY6BzKmM6kPZDy89GnZosb0LL35F3zCdWu9vz1lA=="

    /** A source is fetched again at most this often unless asked to. */
    private const val REFRESH_EVERY_MS = 6L * 60 * 60 * 1000
    private const val MAX_USER_SOURCES = 10
    private const val PREFS = "nuvio_music_module_catalogs"
    private const val KEY_SOURCES = "user_sources"
    private const val KEY_BUILT_IN_OFF = "built_in_off"

    val BUILT_IN: List<MusicModuleCatalogSource> = listOf(
        MusicModuleCatalogSource(COMMUNITY_CATALOG_ID, "Community modules (GitHub)", COMMUNITY_CATALOG_URL, MusicModuleCatalogFormat.CATALOG, builtIn = true),
    )

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val mutex = Mutex()
    private var appContext: Context? = null
    private val rawCache = mutableMapOf<String, ByteArray>()

    private val _sources = MutableStateFlow(BUILT_IN)
    /** Every source, built-in first. */
    val sources: StateFlow<List<MusicModuleCatalogSource>> = _sources.asStateFlow()

    private val _snapshots = MutableStateFlow<Map<String, MusicModuleCatalogSnapshot>>(emptyMap())
    /** What each enabled source offers, by source id. */
    val snapshots: StateFlow<Map<String, MusicModuleCatalogSnapshot>> = _snapshots.asStateFlow()

    private val _refreshing = MutableStateFlow(false)
    val refreshing: StateFlow<Boolean> = _refreshing.asStateFlow()

    @Synchronized
    fun init(context: Context) {
        if (appContext != null) return
        val app = context.applicationContext
        appContext = app
        val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val off = prefs.getStringSet(KEY_BUILT_IN_OFF, emptySet()).orEmpty()
        val user = runCatching {
            json.decodeFromString(ListSerializer(MusicModuleCatalogSource.serializer()), prefs.getString(KEY_SOURCES, "[]") ?: "[]")
        }.getOrDefault(emptyList())
            .filter { !it.builtIn && MusicModuleCatalogParser.isHttpsLink(it.url) && BUILT_IN.none { b -> b.id == it.id } }
            .map { it.copy(format = MusicModuleCatalogFormat.CATALOG) }
            .distinctBy { it.id }
            .take(MAX_USER_SOURCES)
        _sources.value = BUILT_IN.map { it.copy(enabled = it.id !in off) } + user
        _sources.value.forEach { source ->
            cacheFile(source.id)?.takeIf { it.isFile }?.let { f -> runCatching { f.readBytes() }.getOrNull()?.let { rawCache[source.id] = it } }
        }
        rebuild(fromCache = true)
    }

    /** Every entry from every enabled catalog source. */
    fun entries(): List<MusicModuleCatalogEntry> = _snapshots.value.values.flatMap { it.entries }

    /** Every pack from every enabled essentials source. */
    fun essentials(): List<MusicModuleEssential> = _snapshots.value.values.flatMap { it.essentials }

    /** Adds a catalog link of the listener's own. Returns the problem, or null when it was added. */
    fun addSource(url: String, name: String? = null): MusicModuleProblem? {
        val link = url.trim()
        if (!link.contains("://")) return MusicModuleProblem.NOT_A_LINK
        if (!MusicModuleCatalogParser.isHttpsLink(link)) return MusicModuleProblem.NOT_HTTPS
        synchronized(this) {
            if (_sources.value.any { it.url.equals(link, ignoreCase = true) }) return null
            if (_sources.value.count { !it.builtIn } >= MAX_USER_SOURCES) return MusicModuleProblem.BAD_CATALOG
            val id = "user-" + sha1(link).take(12)
            val label = name?.trim()?.takeIf { it.isNotEmpty() }?.take(40) ?: link.substringAfter("://").substringBefore('/')
            _sources.value = _sources.value + MusicModuleCatalogSource(id, label, link, MusicModuleCatalogFormat.CATALOG)
            saveSources()
        }
        return null
    }

    /** Removes one of the listener's own sources. Built-in sources cannot be removed, only switched off. */
    fun removeSource(id: String): Boolean = synchronized(this) {
        val source = _sources.value.firstOrNull { it.id == id } ?: return false
        if (source.builtIn) return false
        _sources.value = _sources.value.filterNot { it.id == id }
        rawCache.remove(id)
        cacheFile(id)?.delete()
        cacheFile("$id.sig")?.delete()
        saveSources()
        rebuild(fromCache = true)
        true
    }

    fun setSourceEnabled(id: String, on: Boolean): Boolean = synchronized(this) {
        if (_sources.value.none { it.id == id }) return false
        _sources.value = _sources.value.map { if (it.id == id) it.copy(enabled = on) else it }
        saveSources()
        rebuild(fromCache = true)
        true
    }

    /**
     * Fetches enabled sources that are due (or all, with [force]). While Data saver is saving, only a forced
     * refresh goes out. A failed fetch keeps the last good copy and records the problem.
     */
    suspend fun refresh(force: Boolean = false) = withContext(Dispatchers.IO) {
        if (appContext == null) return@withContext
        if (!force && MusicDataSaver.saving()) return@withContext
        mutex.withLock {
            _refreshing.value = true
            try {
                val now = System.currentTimeMillis()
                val problems = mutableMapOf<String, MusicModuleProblem>()
                val fetched = mutableSetOf<String>()
                for (source in _sources.value.filter { it.enabled }) {
                    val last = _snapshots.value[source.id]?.fetchedAt
                    if (!force && last != null && now - last < REFRESH_EVERY_MS) continue
                    when (val result = fetchSource(source)) {
                        null -> fetched += source.id
                        else -> problems[source.id] = result
                    }
                }
                rebuild(fromCache = false, problems = problems, fetched = fetched)
            } finally {
                _refreshing.value = false
            }
        }
    }

    /** Recomputes every entry's compatibility, for when a stage registers a new kind. */
    fun onSupportedKindsChanged() {
        synchronized(this) { rebuild(fromCache = null) }
    }

    // null on success
    private fun fetchSource(source: MusicModuleCatalogSource): MusicModuleProblem? = try {
        when (source.format) {
            MusicModuleCatalogFormat.CATALOG -> {
                val bytes = fetch(source.url, MusicModuleCatalogParser.MAX_CATALOG_BYTES.toLong())
                    ?: throw TooBig()
                MusicModuleCatalogParser.parseCatalog(bytes.toString(Charsets.UTF_8), source.id, emptySet())
                    ?: return MusicModuleProblem.BAD_CATALOG
                keep(source.id, bytes)
                null
            }
            MusicModuleCatalogFormat.ESSENTIALS -> {
                val bytes = fetch(source.url, MusicModuleCatalogParser.MAX_ESSENTIALS_BYTES.toLong()) ?: throw TooBig()
                val signature = fetch(source.url + ".sig", 4096L)?.toString(Charsets.UTF_8) ?: throw TooBig()
                val signed = MusicModuleCatalogParser.verifySignature(bytes, signature, ESSENTIALS_PUBLIC_KEY)
                val saved = rawCache[source.id]
                // an older signed list could be replayed to bring back a pack that was taken off, so the number only goes up
                val newerOrSame = saved == null ||
                    MusicModuleCatalogParser.essentialsSequence(bytes) >= MusicModuleCatalogParser.essentialsSequence(saved)
                if (!signed || !newerOrSame) return MusicModuleProblem.BAD_CATALOG
                keep(source.id, bytes)
                cacheFile("${source.id}.sig")?.let { f -> runCatching { f.parentFile?.mkdirs(); f.writeText(signature) } }
                null
            }
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: TooBig) {
        MusicModuleProblem.BAD_CATALOG
    } catch (e: Exception) {
        MusicModuleProblem.UNREACHABLE
    }

    private class TooBig : Exception()

    private fun fetch(url: String, limit: Long): ByteArray? {
        val client = Http.client.newBuilder().followSslRedirects(false).build()
        val request = Request.Builder().url(url).header("User-Agent", "Nuvio").build()
        return client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
            (response.body ?: throw IOException("empty")).byteStream().use { MusicModuleZip.readCapped(it, limit) }
        }
    }

    private fun keep(id: String, bytes: ByteArray) {
        rawCache[id] = bytes
        cacheFile(id)?.let { f ->
            runCatching {
                f.parentFile?.mkdirs()
                val tmp = File(f.path + ".tmp")
                tmp.writeBytes(bytes)
                if (!tmp.renameTo(f)) {
                    f.delete()
                    tmp.renameTo(f)
                }
            }
        }
    }

    /**
     * Rebuilds every snapshot from the copies in memory. [fromCache] true marks them as disk copies, false as
     * just fetched for [fetched] (others keep their mark), null keeps every mark as it was.
     */
    @Synchronized
    private fun rebuild(
        fromCache: Boolean?,
        problems: Map<String, MusicModuleProblem> = emptyMap(),
        fetched: Set<String> = emptySet(),
    ) {
        val supported = MusicModuleHost.supportedKinds.value
        val appVersion = MusicModuleHost.appVersion
        val previous = _snapshots.value
        _snapshots.value = _sources.value.filter { it.enabled }.associate { source ->
            val raw = rawCache[source.id]
            val essentialsOk = source.format == MusicModuleCatalogFormat.ESSENTIALS && raw != null &&
                verifiedOnDisk(source.id, raw)
            val entries = if (source.format == MusicModuleCatalogFormat.CATALOG && raw != null) {
                MusicModuleCatalogParser.parseCatalog(raw.toString(Charsets.UTF_8), source.id, supported, appVersion).orEmpty()
            } else emptyList()
            val essentials = if (essentialsOk && raw != null) MusicModuleCatalogParser.parseEssentials(raw, source.id, supported) else emptyList()
            val file = cacheFile(source.id)
            val old = previous[source.id]
            val cached = when {
                source.id in fetched -> false
                fromCache == null -> old?.fromCache ?: true
                fromCache -> true
                else -> old?.fromCache ?: true
            }
            source.id to MusicModuleCatalogSnapshot(
                source = source,
                entries = entries,
                essentials = essentials,
                fetchedAt = if (source.id in fetched) System.currentTimeMillis()
                else old?.fetchedAt ?: file?.takeIf { it.isFile }?.lastModified(),
                fromCache = cached,
                problem = problems[source.id] ?: if (source.id in fetched) null else old?.problem,
            )
        }
    }

    // a copy on the phone is checked again on the way out, a file on disk can be changed too
    private fun verifiedOnDisk(id: String, bytes: ByteArray): Boolean {
        val signature = cacheFile("$id.sig")?.takeIf { it.isFile }?.let { runCatching { it.readText() }.getOrNull() } ?: return false
        return MusicModuleCatalogParser.verifySignature(bytes, signature, ESSENTIALS_PUBLIC_KEY)
    }

    private fun cacheFile(name: String): File? = appContext?.let { File(it.noBackupFilesDir, "music-module-catalogs/$name.cache") }

    private fun saveSources() {
        val prefs = appContext?.getSharedPreferences(PREFS, Context.MODE_PRIVATE) ?: return
        val user = _sources.value.filter { !it.builtIn }
        val off = _sources.value.filter { it.builtIn && !it.enabled }.map { it.id }.toSet()
        prefs.edit()
            .putString(KEY_SOURCES, json.encodeToString(ListSerializer(MusicModuleCatalogSource.serializer()), user))
            .putStringSet(KEY_BUILT_IN_OFF, off)
            .apply()
    }

    private fun sha1(text: String): String =
        MessageDigest.getInstance("SHA-1").digest(text.toByteArray()).joinToString("") { "%02x".format(it) }
}
