package com.nuvio.tv.franchise

import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.InputStream

/**
 * The franchise packs on this TV: the ones that came with the app, with any newer ones downloaded
 * from Doomsday's GitHub on top.
 *
 * GitHub lists every pack with a fingerprint, so only new and changed packs are downloaded. Each
 * one is checked before it replaces the saved copy, so a bad file or a lost connection leaves the
 * last good road map in place. A pack taken down there stays here.
 */
internal class FranchisePackStore(
    private val dir: File,
    private val openBundled: (String) -> InputStream,
    private val http: OkHttpClient,
    private val listUrl: String = LIST_URL,
    private val rawUrl: String = RAW_URL,
    private val clock: () -> Long = System::currentTimeMillis
) {
    data class Loaded(
        val packs: List<FranchisePack>,
        /** Packs that arrived after the app was installed. */
        val added: Set<String>,
        /** When the copy on this TV was last known to be current. */
        val currentAt: Long
    )

    private val lock = Mutex()
    private val packDir = File(dir, "packs")
    private val emblemDir = File(dir, "emblems")
    private val indexFile = File(dir, "index.json")

    private var bundledAt = 0L
    private var bundledShas: Map<String, String> = emptyMap()
    private var bundled: List<FranchisePack> = emptyList()

    suspend fun load(): Loaded = withContext(Dispatchers.IO) { lock.withLock { read() } }

    private fun read(): Loaded {
        if (bundled.isEmpty()) {
            val o = JSONObject(openBundled("packs.json").use { it.readBytes().decodeToString() })
            bundledAt = o.getLong("at")
            bundledShas = o.getJSONObject("shas").strings()
            val list = o.getJSONArray("packs")
            bundled = (0 until list.length()).mapNotNull { FranchisePackParser.parse(list.getJSONObject(it)) }
        }
        val index = readIndex()
        val packs = LinkedHashMap<String, FranchisePack>()
        bundled.forEach { packs[it.id] = it }
        index.shas.forEach { (id, sha) ->
            // An app update can bring a newer copy than the last download.
            val stale = id in bundledShas && (bundledShas[id] == sha || index.changedAt[id]?.let { it < bundledAt } == true)
            if (!stale) readPack(id)?.let { packs[id] = it }
        }
        return Loaded(
            packs.values.sortedWith(compareByDescending<FranchisePack> { it.popularity }.thenBy { it.name }),
            index.shas.keys.filterTo(HashSet()) { it !in bundledShas && it in packs },
            maxOf(index.checkedAt, bundledAt)
        )
    }

    fun checkedAt(): Long = readIndex().checkedAt

    /** Where [name]'s picture is, or null when this TV has no such emblem. */
    fun emblem(name: String): String? {
        val saved = File(emblemDir, "$name.svg")
        if (saved.exists()) return "file://" + saved.absolutePath
        val here = runCatching { openBundled("emblems/$name.svg").close() }.isSuccess
        return if (here) "file:///android_asset/franchises/emblems/$name.svg" else null
    }

    /**
     * Downloads new and changed packs. True when anything changed. Throws when GitHub can't be
     * reached; what was saved before that stays.
     */
    suspend fun update(): Boolean = withContext(Dispatchers.IO) {
        lock.withLock {
            read()
            packDir.mkdirs()
            emblemDir.mkdirs()
            var index = readIndex()
            val listing = get(listUrl, MAX_LIST, index.etag)
            if (listing == null) {
                saveIndex(index.copy(checkedAt = clock()))
                return@withLock false
            }
            val files = JSONArray(listing.first)
            var changed = false
            var complete = true
            for (i in 0 until files.length()) {
                ensureActive()
                val f = files.getJSONObject(i)
                val name = f.optString("name")
                val id = name.removeSuffix(".json")
                val sha = f.optString("sha")
                if (f.optString("type") != "file" || id == name || id == "schema" || !FranchisePackParser.slug.matches(id)) continue
                if ((index.shas[id] ?: bundledShas[id]) == sha || index.rejected[id] == sha) continue
                val text = runCatching { get("${rawUrl}packs/$name", MAX_PACK)!!.first }
                    .onFailure { complete = false; Log.w(TAG, "$name: ${it.message}") }.getOrNull() ?: continue
                val pack = FranchisePackParser.parse(text, id)
                if (pack == null) {
                    Log.w(TAG, "$name isn't a valid pack, keeping the saved copy")
                    index = index.copy(rejected = index.rejected + (id to sha))
                    saveIndex(index)
                    continue
                }
                if (emblem(pack.emblem) == null) runCatching { saveEmblem(pack.emblem) }
                replace(File(packDir, "$id.json"), text)
                index = index.copy(
                    shas = index.shas + (id to sha), changedAt = index.changedAt + (id to clock()), rejected = index.rejected - id
                )
                saveIndex(index)
                changed = true
            }
            // Only a finished round may use the "nothing changed" answer next time.
            saveIndex(if (complete) index.copy(etag = listing.second, checkedAt = clock()) else index.copy(etag = null))
            if (!complete) error("Some packs could not be downloaded")
            changed
        }
    }

    private fun saveEmblem(name: String) {
        val svg = get("${rawUrl}web/public/emblems/$name.svg", MAX_EMBLEM)!!.first
        require("<svg" in svg && "<script" !in svg && "<!ENTITY" !in svg && "<image" !in svg)
        replace(File(emblemDir, "$name.svg"), svg)
    }

    /** The text and its ETag, or null when it hasn't changed since [etag]. */
    private fun get(url: String, max: Long, etag: String? = null): Pair<String, String?>? {
        val request = Request.Builder().url(url).header("User-Agent", "NuvioTV")
            .apply { etag?.let { header("If-None-Match", it) } }.build()
        http.newCall(request).execute().use { r ->
            if (r.code == 304) return null
            check(r.isSuccessful) { "HTTP ${r.code}" }
            val source = r.body.source()
            check(!source.request(max + 1)) { "Too large" }
            return source.readUtf8() to r.header("ETag")
        }
    }

    private fun readPack(id: String): FranchisePack? =
        runCatching { FranchisePackParser.parse(File(packDir, "$id.json").readText(), id) }.getOrNull()

    private data class Index(
        val etag: String? = null,
        val checkedAt: Long = 0L,
        val shas: Map<String, String> = emptyMap(),
        val changedAt: Map<String, Long> = emptyMap(),
        /** Copies that weren't valid, so the same bad file isn't downloaded every day. */
        val rejected: Map<String, String> = emptyMap()
    )

    private fun readIndex(): Index = runCatching {
        val o = JSONObject(indexFile.readText())
        val times = o.getJSONObject("changedAt")
        Index(
            o.optString("etag").ifEmpty { null }, o.optLong("checkedAt"), o.getJSONObject("shas").strings(),
            times.keys().asSequence().associateWith(times::getLong), o.getJSONObject("rejected").strings()
        )
    }.getOrDefault(Index())

    private fun saveIndex(i: Index) = replace(
        indexFile,
        JSONObject().put("etag", i.etag.orEmpty()).put("checkedAt", i.checkedAt).put("shas", JSONObject(i.shas))
            .put("changedAt", JSONObject(i.changedAt)).put("rejected", JSONObject(i.rejected)).toString()
    )

    private fun JSONObject.strings(): Map<String, String> = keys().asSequence().associateWith(::getString)

    companion object {
        private const val TAG = "FranchisePacks"
        const val LIST_URL = "https://api.github.com/repos/tjklint/jellyfin-doomsday/contents/packs"
        const val RAW_URL = "https://raw.githubusercontent.com/tjklint/jellyfin-doomsday/main/"
        private const val MAX_LIST = 1L shl 20
        private const val MAX_PACK = 2L shl 20
        private const val MAX_EMBLEM = 128L shl 10
    }
}

/** Writes next to [file] first, so an interrupted write never leaves half a file. */
internal fun replace(file: File, text: String) {
    file.parentFile?.mkdirs()
    val tmp = File(file.parentFile, file.name + ".tmp")
    tmp.writeText(text)
    if (!tmp.renameTo(file)) {
        file.delete()
        check(tmp.renameTo(file)) { "Could not save ${file.name}" }
    }
}
