package com.nuvio.app.music

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** What the search index of the WebDAV server looks like right now. */
internal data class WebDavIndexState(
    val indexing: Boolean = false,
    /** Audio files in the index; while the first walk runs, the files found so far. */
    val entryCount: Int = 0,
    /** When the last complete walk finished, in epoch milliseconds; 0 when there is none. */
    val lastIndexedMs: Long = 0L,
    /** True when a limit (depth, file count or folder count) left part of the server out. */
    val truncated: Boolean = false,
    /** Why the last walk failed, or null. */
    val error: String? = null,
)

/**
 * A small saved index of the audio files on the configured WebDAV server, so a search never has to
 * crawl the server. It is built by walking the folders (see [MusicWebDavIndexLogic.walk]) on a
 * background coroutine, kept in memory, saved to one JSON file, and rebuilt when it is more than a day
 * old, when the server changes, or when the user asks.
 */
internal object MusicWebDavIndex {
    private const val FILE_NAME = "music_webdav_index.json"

    /** How long the first search waits for the first files of a walk that has only just started. */
    private const val FirstIndexWaitMs = 8_000L

    /** A walk that failed is not retried by itself for this long. */
    private const val RetryAfterFailureMs = 10L * 60L * 1000L

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Any()

    private val _state = MutableStateFlow(WebDavIndexState())
    val state: StateFlow<WebDavIndexState> = _state.asStateFlow()

    @Volatile
    private var entries: List<WebDavIndexEntry> = emptyList()

    @Volatile
    private var loadedKey: String? = null

    private var job: Job? = null
    private var jobKey: String? = null

    @Volatile
    private var lastAttemptMs = 0L

    private fun currentKey(): String? {
        val config = MusicWebDav.config.value
        return if (config.configured) MusicWebDavIndexLogic.indexKey(config.url, config.username) else null
    }

    private fun file(context: Context) = File(context.applicationContext.filesDir, FILE_NAME)

    /** Reads the saved index for the configured server into memory. Blocking: call it off the main thread. */
    private fun load(context: Context) {
        synchronized(lock) {
            val key = currentKey()
            if (key == loadedKey) return
            val running = job
            if (running != null && running.isActive && jobKey != key) running.cancel()
            entries = emptyList()
            loadedKey = key
            _state.value = WebDavIndexState()
            if (key == null) return
            val saved = readFile(file(context), key, MusicWebDav.config.value.url) ?: return
            entries = saved.entries
            _state.value = WebDavIndexState(
                indexing = running?.isActive == true && jobKey == key,
                entryCount = saved.entries.size,
                lastIndexedMs = saved.indexedAt,
                truncated = saved.truncated,
            )
        }
    }

    /** Loads the saved index and starts a walk when there is none or it is stale. Returns at once. */
    fun ensureFresh(context: Context) {
        val app = context.applicationContext
        scope.launch {
            load(app)
            if (currentKey() == null) return@launch
            if (entries.isEmpty() || MusicWebDavIndexLogic.isStale(_state.value.lastIndexedMs, System.currentTimeMillis())) {
                start(app, force = false)
            }
        }
    }

    /** Walks the server again now, whatever the age of the index. Returns at once. */
    fun refresh(context: Context) {
        val app = context.applicationContext
        scope.launch {
            load(app)
            start(app, force = true)
        }
    }

    /** Forgets the index and deletes its file, for when the server is removed. */
    fun clear(context: Context) {
        synchronized(lock) {
            job?.cancel()
            job = null
            jobKey = null
            entries = emptyList()
            loadedKey = null
            lastAttemptMs = 0L
            _state.value = WebDavIndexState()
            runCatching { file(context).delete() }
        }
    }

    /**
     * The audio files that match [query], best first, at most [limit]. An index that does not exist yet
     * is started, and the first search waits a few seconds for its first files; an old one is searched
     * as it is while a new one is built.
     */
    suspend fun search(context: Context, query: String, limit: Int): List<WebDavIndexEntry> {
        val app = context.applicationContext
        load(app)
        if (currentKey() == null) return emptyList()
        if (entries.isEmpty() || MusicWebDavIndexLogic.isStale(_state.value.lastIndexedMs, System.currentTimeMillis())) {
            start(app, force = false)
        }
        if (entries.isEmpty()) {
            withTimeoutOrNull(FirstIndexWaitMs) { state.first { it.entryCount > 0 || !it.indexing } }
        }
        return MusicWebDavIndexLogic.search(entries, query, limit)
    }

    private fun start(app: Context, force: Boolean) {
        synchronized(lock) {
            val config = MusicWebDav.config.value
            if (!config.configured) return
            if (job?.isActive == true) return
            val now = System.currentTimeMillis()
            if (!force && _state.value.error != null && now - lastAttemptMs < RetryAfterFailureMs) return
            val key = MusicWebDavIndexLogic.indexKey(config.url, config.username)
            lastAttemptMs = now
            jobKey = key
            _state.update { it.copy(indexing = true, error = null) }
            job = scope.launch { runWalk(app, config.url, key) }
        }
    }

    private suspend fun runWalk(app: Context, rootUrl: String, key: String) {
        // With nothing indexed yet, files show up in searches while the walk goes on. A refresh keeps
        // the old index until the new one is complete.
        val publishProgress = synchronized(lock) { entries.isEmpty() }
        try {
            val result = MusicWebDavIndexLogic.walk(
                rootUrl = rootUrl,
                list = { url -> MusicWebDav.list(app, url).getOrThrow() },
                onProgress = { partial ->
                    if (publishProgress) {
                        synchronized(lock) {
                            if (loadedKey == key) {
                                entries = partial
                                _state.update { it.copy(entryCount = partial.size) }
                            }
                        }
                    }
                }
            )
            val now = System.currentTimeMillis()
            synchronized(lock) {
                // The server was changed or removed while this walk ran: its files are not wanted.
                if (currentKey() != key || loadedKey != key) {
                    _state.update { it.copy(indexing = false) }
                    return
                }
                entries = result.entries
                _state.value = WebDavIndexState(
                    indexing = false,
                    entryCount = result.entries.size,
                    lastIndexedMs = now,
                    truncated = result.truncated,
                )
            }
            writeFile(file(app), key, rootUrl, now, result)
        } catch (cancelled: CancellationException) {
            _state.update { it.copy(indexing = false) }
            throw cancelled
        } catch (error: Exception) {
            android.util.Log.w("MusicWebDavIndex", "indexing failed: ${error.message}")
            _state.update {
                it.copy(
                    indexing = false,
                    error = error.message?.takeIf { message -> message.isNotBlank() } ?: error.javaClass.simpleName
                )
            }
        }
    }

    private class SavedIndex(
        val entries: List<WebDavIndexEntry>,
        val indexedAt: Long,
        val truncated: Boolean,
    )

    private fun writeFile(target: File, key: String, rootUrl: String, indexedAt: Long, result: WebDavWalkResult) {
        runCatching {
            val items = JSONArray()
            result.entries.forEach { entry ->
                items.put(
                    JSONArray()
                        .put(MusicWebDavIndexLogic.relativeUrl(rootUrl, entry.url))
                        .put(entry.size)
                )
            }
            val json = JSONObject()
                .put("key", key)
                .put("indexedAt", indexedAt)
                .put("truncated", result.truncated)
                .put("items", items)
            val temp = File(target.parentFile, target.name + ".tmp")
            temp.writeText(json.toString())
            if (!temp.renameTo(target)) {
                target.delete()
                temp.renameTo(target)
            }
        }.onFailure { android.util.Log.w("MusicWebDavIndex", "could not save the index: ${it.message}") }
    }

    private fun readFile(source: File, key: String, rootUrl: String): SavedIndex? {
        if (!source.isFile) return null
        return runCatching {
            val json = JSONObject(source.readText())
            if (json.optString("key") != key) return@runCatching null
            val items = json.optJSONArray("items") ?: return@runCatching null
            val list = ArrayList<WebDavIndexEntry>(items.length())
            for (i in 0 until items.length()) {
                val item = items.optJSONArray(i) ?: continue
                val stored = item.optString(0).takeIf { it.isNotBlank() } ?: continue
                MusicWebDavIndexLogic.entryFromUrl(
                    rootUrl,
                    MusicWebDavIndexLogic.absoluteUrl(rootUrl, stored),
                    item.optLong(1, 0L)
                )?.let(list::add)
            }
            SavedIndex(list, json.optLong("indexedAt", 0L), json.optBoolean("truncated", false))
        }.getOrNull()
    }
}
