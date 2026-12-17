@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.nuvio.app.music

import com.nuvio.app.core.logging.InAppLogger
import com.nuvio.app.music.engine.data.YtMusicRepository
import com.nuvio.app.music.engine.data.model.SearchFilter
import com.nuvio.app.music.engine.data.model.SearchResult
import com.nuvio.app.music.engine.data.model.Song
import com.nuvio.app.music.engine.data.model.artworkAt
import com.nuvio.app.music.engine.data.model.durationMillis
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

/**
 * iOS Party Mode manager: hosts the LAN guest page, tracks guest additions and approval
 * requests, and lets the shared Party screen lock the party, require approval, approve or
 * reject requests, and clear additions. State transitions mirror Android's MusicPartyManager.
 */
actual object MusicPartyManager {
    private const val TAG = "MusicPartyIos"
    private const val MAX_GUEST_ID = 64
    private const val MAX_GUEST_NAME = 24

    private val lock = SynchronizedObject()
    private val _state = MutableStateFlow(MusicPartyState())
    actual val state: StateFlow<MusicPartyState> = _state.asStateFlow()

    private var server: IosMusicPartyServer? = null
    private val addedByGuests = LinkedHashMap<String, String>()
    private val owners = LinkedHashMap<String, String>()
    private val partySongs = LinkedHashSet<String>()
    private val pending = LinkedHashMap<String, PartyPendingRequest>()

    actual val isLocked: Boolean get() = _state.value.locked
    actual val needsApproval: Boolean get() = _state.value.requireApproval

    actual fun start() {
        synchronized(lock) {
            if (server != null) return
            MusicPlayer.init()
            val token = randomLanToken(10)
            val candidate = IosMusicPartyServer(token, iosDeviceDisplayName())
            var port = -1
            var failureMessage: String? = null
            try {
                port = candidate.start()
            } catch (failure: Throwable) {
                failureMessage = failure.message ?: "Couldn't start the party."
            }
            if (failureMessage != null) {
                runCatching { candidate.stop() }
                _state.value = MusicPartyState(error = failureMessage)
                return
            }
            server = candidate
            addedByGuests.clear()
            owners.clear()
            partySongs.clear()
            pending.clear()
            val ip = DeviceIpAddress.get()
            _state.value = if (ip.isNullOrBlank()) {
                MusicPartyState(
                    running = true,
                    url = null,
                    error = "No network address found. Connect this device to Wi-Fi or Ethernet.",
                )
            } else {
                MusicPartyState(running = true, url = "http://$ip:$port/party/$token/")
            }
        }
    }

    actual fun stop() {
        val old = synchronized(lock) {
            val current = server
            server = null
            addedByGuests.clear()
            owners.clear()
            partySongs.clear()
            pending.clear()
            _state.value = MusicPartyState()
            current
        }
        runCatching { old?.stop() }
    }

    actual fun setLocked(locked: Boolean) {
        _state.update { it.copy(locked = locked) }
    }

    actual fun setRequireApproval(required: Boolean) {
        _state.update { it.copy(requireApproval = required) }
    }

    actual fun approvePending(id: String) {
        val request = synchronized(lock) { pending.remove(id) } ?: return
        try {
            val result = runCatching { MusicPlayer.enqueue(request.song) }
                .onFailure { InAppLogger.warn(TAG, "couldn't enqueue approved song: ${it.message}") }
                .getOrNull()
            if (result == QueueAddResult.ADDED || result == QueueAddResult.STARTED) {
                recordAddition(request.song.videoId, request.guestName, request.guestId)
            }
        } finally {
            synchronized(lock) {
                _state.update { it.copy(pending = pending.values.toList()) }
            }
        }
    }

    actual fun rejectPending(id: String) {
        synchronized(lock) {
            pending.remove(id)
            _state.update { it.copy(pending = pending.values.toList()) }
        }
    }

    /** Called by the party server when a guest asks to add a song and approval is required. */
    internal fun submitPending(song: Song, guestId: String, guestName: String): PartyPendingRequest? =
        synchronized(lock) {
            if (server == null) return@synchronized null
            val request = PartyPendingRequest(
                id = randomLanToken(12),
                song = song,
                guestId = guestId.take(MAX_GUEST_ID),
                guestName = guestName.take(MAX_GUEST_NAME),
            )
            pending[request.id] = request
            _state.update { it.copy(pending = pending.values.toList()) }
            request
        }

    internal fun recordAddition(videoId: String, name: String, guestId: String) {
        synchronized(lock) {
            if (server != null) {
                partySongs.add(videoId)
                if (name.isNotBlank()) addedByGuests[videoId] = name
                if (guestId.isNotBlank()) owners[videoId] = guestId
                _state.update { it.copy(additions = partySongs.size) }
            }
        }
    }

    internal actual fun forgetAddition(videoId: String) {
        synchronized(lock) {
            partySongs.remove(videoId)
            addedByGuests.remove(videoId)
            owners.remove(videoId)
            _state.update { it.copy(additions = partySongs.size) }
        }
    }

    actual fun clearAdditions() {
        synchronized(lock) {
            partySongs.clear()
            addedByGuests.clear()
            owners.clear()
            _state.update { it.copy(additions = 0) }
        }
    }

    actual fun addedBy(videoId: String): String? = synchronized(lock) { addedByGuests[videoId] }

    internal fun ownerOf(videoId: String): String? = synchronized(lock) { owners[videoId] }
}

/**
 * HTTP handler for Party Mode. Mirrors Android's `MusicPartyServer` under `/party/<token>/`:
 *
 *  - `GET  /party/<token>/` -> self-contained guest page (search, add, up-next, remove own
 *    songs, skip vote, polls `api/state`)
 *  - `GET  /party/<token>/api/state?guestId=...` -> playback/queue/pending/lock JSON
 *  - `GET  /party/<token>/api/search?q=...` -> YouTube Music song search (15 s timeout, 24 max)
 *  - `POST /party/<token>/api/add` -> add `{videoId, guestId, name}` (locked / approval /
 *    duplicate / started / added / unknown / pending responses)
 *  - `POST /party/<token>/api/remove` -> `{videoId, guestId}` removes the guest's own upcoming
 *    song
 *  - `POST /party/<token>/api/vote` -> `{guestId}` one vote per phone, two votes skip the
 *    current track
 *
 * Requests outside the token prefix receive 403 "This party link is not valid.". Search
 * results are cached (LRU, 300 entries) so guests can only queue songs the host's device
 * looked up. Guest-side calls into [MusicPlayer] hop to the main dispatcher like Android hops
 * to the main looper.
 */
private class IosMusicPartyServer(
    private val token: String,
    private val deviceName: String,
) {
    private val lock = SynchronizedObject()
    private val foundSongs = LinkedHashMap<String, Song>()
    private val skipVoters = LinkedHashSet<String>()
    private var voteSongId: String? = null
    private val http = MusicLanHttpServer(tag = TAG) { request -> handle(request) }

    fun start(): Int = http.start()

    fun stop() {
        http.stop()
    }

    private suspend fun handle(request: LanHttpRequest): LanHttpResponse {
        val prefix = "/party/$token"
        if (!request.path.startsWith(prefix)) return lanTextResponse(FORBIDDEN_MESSAGE, status = 403)
        val path = request.path.removePrefix(prefix).trim('/')
        return try {
            val guestId = request.query["guestId"]?.take(MAX_GUEST_ID)
            when {
                path.isEmpty() -> lanHtmlResponse(
                    partyGuestPage(),
                    headers = listOf("X-Content-Type-Options" to "nosniff"),
                )
                path == "api/state" -> lanJsonResponse(stateJson(guestId))
                path == "api/search" -> lanJsonResponse(searchJson(request.query["q"]))
                path == "api/add" && request.method == "POST" -> lanJsonResponse(addJson(request))
                path == "api/remove" && request.method == "POST" -> lanJsonResponse(removeJson(request))
                path == "api/vote" && request.method == "POST" -> lanJsonResponse(voteJson(request))
                else -> lanNotFound()
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Throwable) {
            InAppLogger.warn(TAG, "request ${request.path} failed: ${failure.message}")
            lanJsonResponse("""{"ok":false,"status":"error"}""", status = 500)
        }
    }

    // ---- API responses (field names/order mirror MusicPartyServer.kt on Android) ----

    private fun stateJson(guestId: String?): String {
        val playback = MusicPlayer.state.value
        val current = playback.queue.getOrNull(playback.index) ?: playback.song
        syncVotes(current?.videoId)
        val upNext = if (playback.queue.isEmpty() || playback.index < 0) {
            emptyList()
        } else {
            playback.queue.drop(playback.index + 1).take(40)
        }
        val party = MusicPartyManager.state.value
        val (skipVotes, hasVoted) = synchronized(lock) {
            skipVoters.size to (guestId != null && skipVoters.contains(guestId))
        }
        return buildJsonObject {
            put("running", true)
            put("locked", party.locked)
            put("requireApproval", party.requireApproval)
            put("pendingCount", party.pending.size)
            put("device", deviceName)
            put("additions", party.additions)
            if (current != null) {
                put("now", songJson(current, guestId))
            } else {
                put("now", JsonNull)
            }
            put("positionMs", playback.positionMs)
            put(
                "durationMs",
                if (playback.durationMs > 0L) playback.durationMs else (current?.durationMillis() ?: 0L),
            )
            put("isPlaying", playback.isPlaying)
            put("skipVotes", skipVotes)
            put("skipVotesNeeded", SKIP_VOTES_NEEDED)
            put("voted", hasVoted)
            put("queue", buildJsonArray { upNext.forEach { add(songJson(it, guestId)) } })
        }.toString()
    }

    private fun songJson(song: Song, guestId: String? = null): JsonObject = buildJsonObject {
        put("videoId", song.videoId)
        put("title", song.title)
        put("artist", song.artist)
        put("album", song.albumName ?: "")
        put("thumb", song.thumbnailUrl?.artworkAt(480) ?: "")
        put("durationText", song.durationText ?: "")
        put("addedBy", MusicPartyManager.addedBy(song.videoId) ?: "")
        put(
            "mine",
            guestId != null && guestId.isNotBlank() &&
                MusicPartyManager.ownerOf(song.videoId) == guestId,
        )
    }

    private fun syncVotes(currentId: String?) {
        synchronized(lock) {
            if (currentId == null) {
                voteSongId = null
                skipVoters.clear()
            } else if (voteSongId != currentId) {
                voteSongId = currentId
                skipVoters.clear()
            }
        }
    }

    private suspend fun searchJson(query: String?): String {
        val q = query?.trim().orEmpty()
        if (q.isEmpty()) {
            return buildJsonObject {
                put("ok", true)
                put("songs", buildJsonArray {})
            }.toString()
        }
        val found = try {
            withTimeoutOrNull(SEARCH_TIMEOUT_MS) {
                YtMusicRepository.search(q, SearchFilter.SONGS)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            null
        }
        val results = found?.getOrNull().orEmpty()
        val songs = results.mapNotNull { result ->
            when (result) {
                is SearchResult.TopTrack -> result.song
                is SearchResult.Track -> result.song
                else -> null
            }
        }
            .filter { it.videoId.isNotBlank() }
            .distinctBy { it.videoId }
            .take(MAX_SEARCH_RESULTS)
        synchronized(lock) {
            songs.forEach { song ->
                foundSongs.remove(song.videoId)
                foundSongs[song.videoId] = song
            }
            while (foundSongs.size > MAX_FOUND_SONGS) {
                val oldest = foundSongs.entries.firstOrNull()?.key ?: break
                foundSongs.remove(oldest)
            }
        }
        return buildJsonObject {
            put("ok", true)
            put("songs", buildJsonArray { songs.forEach { add(songJson(it)) } })
        }.toString()
    }

    private fun lookupFoundSong(videoId: String): Song? = synchronized(lock) {
        val song = foundSongs.remove(videoId) ?: return@synchronized null
        foundSongs[videoId] = song
        song
    }

    private suspend fun addJson(request: LanHttpRequest): String {
        val fields = parseBodyFields(request)
        val videoId = fields["videoId"].orEmpty().ifBlank { request.query["videoId"].orEmpty() }
        val guestId = mergedField("guestId", fields, request).take(MAX_GUEST_ID)
        val guestName = mergedField("name", fields, request).trim().take(MAX_GUEST_NAME)
        if (MusicPartyManager.isLocked) return jsonStatus(ok = false, status = "locked")
        val song = lookupFoundSong(videoId) ?: return jsonStatus(ok = false, status = "unknown")
        if (MusicPartyManager.needsApproval) {
            val pending = MusicPartyManager.submitPending(song, guestId, guestName)
                ?: return jsonStatus(ok = false, status = "error")
            return buildJsonObject {
                put("ok", true)
                put("status", "pending")
                put("id", pending.id)
            }.toString()
        }
        val enqueued = try {
            withContext(Dispatchers.Main) { MusicPlayer.enqueue(song) }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            null
        }
        val result = enqueued ?: return jsonStatus(ok = false, status = "timeout")
        return when (result) {
            QueueAddResult.ADDED, QueueAddResult.STARTED -> {
                MusicPartyManager.recordAddition(song.videoId, guestName, guestId)
                jsonStatus(ok = true, status = if (result == QueueAddResult.STARTED) "started" else "added")
            }
            QueueAddResult.ALREADY_QUEUED -> jsonStatus(ok = true, status = "duplicate")
            QueueAddResult.INVALID -> jsonStatus(ok = false, status = "unknown")
        }
    }

    private suspend fun removeJson(request: LanHttpRequest): String {
        val fields = parseBodyFields(request)
        val videoId = fields["videoId"].orEmpty().ifBlank { request.query["videoId"].orEmpty() }
        val guestId = mergedField("guestId", fields, request).take(MAX_GUEST_ID)
        if (guestId.isBlank() || MusicPartyManager.ownerOf(videoId) != guestId) {
            return jsonStatus(ok = false, status = "denied")
        }
        val removed = try {
            withContext(Dispatchers.Main) {
                runCatching { MusicPlayer.removeUpcoming(videoId) }.getOrDefault(false)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            false
        }
        if (!removed) return jsonStatus(ok = false, status = "not_removable")
        MusicPartyManager.forgetAddition(videoId)
        return jsonStatus(ok = true, status = "removed")
    }

    private suspend fun voteJson(request: LanHttpRequest): String {
        val fields = parseBodyFields(request)
        val guestId = mergedField("guestId", fields, request).take(MAX_GUEST_ID)
        if (guestId.isBlank()) return jsonStatus(ok = false, status = "invalid")
        val playback = MusicPlayer.state.value
        val current = playback.queue.getOrNull(playback.index) ?: playback.song
            ?: return jsonStatus(ok = false, status = "no_track")
        syncVotes(current.videoId)
        val alreadyVoted = synchronized(lock) { !skipVoters.add(guestId) }
        if (alreadyVoted) {
            val votes = synchronized(lock) { skipVoters.size }
            return buildJsonObject {
                put("ok", true)
                put("status", "already")
                put("votes", votes)
                put("needed", SKIP_VOTES_NEEDED)
            }.toString()
        }
        val votes = synchronized(lock) { skipVoters.size }
        val skipped = if (votes >= SKIP_VOTES_NEEDED) {
            val didSkip = try {
                withContext(Dispatchers.Main) {
                    runCatching {
                        MusicPlayer.next()
                        true
                    }.getOrDefault(false)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Throwable) {
                false
            }
            if (didSkip) {
                synchronized(lock) { skipVoters.clear() }
            }
            didSkip
        } else {
            false
        }
        return buildJsonObject {
            put("ok", true)
            put("status", if (skipped) "skipped" else "voted")
            put("votes", votes)
            put("needed", SKIP_VOTES_NEEDED)
        }.toString()
    }

    private fun parseBodyFields(request: LanHttpRequest): Map<String, String> {
        val text = request.body.decodeToString().trim()
        if (text.isEmpty()) return emptyMap()
        val contentType = request.header("content-type")?.lowercase().orEmpty()
        if (text.startsWith("{") || "json" in contentType) {
            val obj = runCatching {
                partyJson.parseToJsonElement(text) as? JsonObject
            }.getOrNull() ?: return emptyMap()
            val fields = LinkedHashMap<String, String>()
            for ((key, element) in obj) {
                val primitive = element as? JsonPrimitive ?: continue
                if (primitive is JsonNull) continue
                fields[key] = primitive.contentOrNull.orEmpty()
            }
            return fields
        }
        if ("application/x-www-form-urlencoded" in contentType || '=' in text) {
            return lanParseFormBody(text)
        }
        return emptyMap()
    }

    private fun mergedField(
        name: String,
        fields: Map<String, String>,
        request: LanHttpRequest,
    ): String = fields[name]?.takeIf { it.isNotBlank() } ?: request.query[name].orEmpty()

    private fun jsonStatus(ok: Boolean, status: String): String = buildJsonObject {
        put("ok", ok)
        put("status", status)
    }.toString()

    private fun partyGuestPage(): String = GUEST_PAGE_HTML

    private companion object {
        const val TAG = "MusicPartyIos"
        const val SKIP_VOTES_NEEDED = 2
        const val MAX_FOUND_SONGS = 300
        const val MAX_SEARCH_RESULTS = 24
        const val SEARCH_TIMEOUT_MS = 15_000L
        const val MAX_GUEST_ID = 64
        const val MAX_GUEST_NAME = 24
        const val FORBIDDEN_MESSAGE = "This party link is not valid."
    }
}

private val partyJson = Json {
    ignoreUnknownKeys = true
    isLenient = true
}

/**
 * Self-contained guest page matching the routes above (Android loads this same experience from
 * `assets/party/index.html`; the iOS build ships it inline). No dynamic data is embedded: the
 * page fetches `/api/state`, `/api/search`, `/api/add`, `/api/remove` and `/api/vote` with
 * relative URLs under the party link and stores the guest id/name in localStorage.
 */
private val GUEST_PAGE_HTML: String = """
<!doctype html>
<html lang="en">
<head>
  <meta charset="utf-8">
  <meta name="viewport" content="width=device-width, initial-scale=1">
  <title>Nuvio Music Party</title>
  <style>
    :root { color-scheme: dark; --bg:#07070a; --surface:#15151c; --surface2:#20202a; --line:#2a2a36; --text:#f5f5f7; --muted:#a6a6b2; --dim:#74747f; --accent:#0a84ff; --teal:#2dd4bf; --coral:#fb7185; }
    * { box-sizing: border-box; }
    html, body { margin: 0; min-height: 100%; }
    body { background: var(--bg); color: var(--text); font-family: system-ui, -apple-system, "Segoe UI", sans-serif; }
    main { max-width: 720px; margin: 0 auto; padding: 22px 16px 60px; }
    header { display: flex; align-items: center; gap: 12px; padding-bottom: 14px; border-bottom: 1px solid var(--line); }
    .brand { font-size: 24px; font-weight: 800; letter-spacing: -.02em; }
    .dot { width: 8px; height: 8px; border-radius: 50%; background: var(--teal); flex: none; }
    .dot.off { background: var(--dim); }
    .dot.locked { background: var(--coral); }
    .status { color: var(--muted); font-size: 12px; margin-left: auto; }
    .banner { margin-top: 14px; padding: 11px 14px; border-radius: 12px; background: rgba(251,113,133,.14); color: var(--coral); font-size: 13px; font-weight: 600; display: none; }
    .banner.on { display: block; }
    .card { margin-top: 14px; background: var(--surface); border: 1px solid var(--line); border-radius: 16px; padding: 14px; }
    .eyebrow { font-size: 10px; letter-spacing: 1.4px; font-weight: 700; color: var(--teal); text-transform: uppercase; }
    .row { display: flex; align-items: center; gap: 12px; }
    .art { width: 54px; height: 54px; border-radius: 10px; background: var(--surface2); overflow: hidden; flex: none; display: flex; align-items: center; justify-content: center; color: var(--dim); font-size: 20px; }
    .art img { width: 100%; height: 100%; object-fit: cover; display: block; }
    .meta { min-width: 0; flex: 1; }
    .title { font-weight: 700; font-size: 15px; white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
    .sub { color: var(--muted); font-size: 12px; white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
    .progress { height: 4px; border-radius: 99px; background: var(--surface2); margin-top: 12px; overflow: hidden; }
    .progress > div { height: 100%; background: var(--accent); width: 0; }
    .times { display: flex; justify-content: space-between; color: var(--dim); font-size: 11px; margin-top: 5px; }
    .search { display: flex; gap: 8px; margin-top: 14px; }
    .search input { flex: 1; min-width: 0; background: var(--surface); border: 1px solid var(--line); color: var(--text); border-radius: 999px; padding: 11px 15px; font-size: 14px; outline: none; }
    .search input:focus { border-color: var(--accent); }
    .btn { border: 0; border-radius: 999px; padding: 10px 15px; font-size: 13px; font-weight: 700; background: var(--accent); color: #071018; cursor: pointer; }
    .btn.ghost { background: var(--surface2); color: var(--text); }
    .btn.small { padding: 7px 12px; font-size: 12px; }
    .btn:disabled { opacity: .45; cursor: default; }
    h2 { font-size: 14px; margin: 22px 0 8px; display: flex; align-items: center; gap: 8px; }
    h2 .count { color: var(--dim); font-size: 11px; font-weight: 500; }
    .list { list-style: none; margin: 0; padding: 0; }
    .list li { display: flex; align-items: center; gap: 11px; padding: 9px 4px; border-bottom: 1px solid #1b1b24; }
    .list .art { width: 42px; height: 42px; border-radius: 8px; }
    .dur { color: var(--dim); font-size: 11px; flex: none; }
    .empty { color: var(--muted); font-size: 13px; padding: 10px 4px; }
    .msg { min-height: 18px; color: var(--muted); font-size: 12px; margin-top: 10px; }
    input.name { width: 100%; background: var(--surface); border: 1px solid var(--line); color: var(--text); border-radius: 10px; padding: 10px 12px; font-size: 13px; outline: none; }
    input.name:focus { border-color: var(--accent); }
    .skip { margin-top: 10px; }
    footer { margin-top: 26px; color: var(--dim); font-size: 11px; text-align: center; line-height: 1.6; }
  </style>
</head>
<body>
<main>
  <header>
    <span id="dot" class="dot off"></span>
    <div>
      <div class="brand">Nuvio Music Party</div>
      <div class="status" id="status">Connecting...</div>
    </div>
  </header>
  <div id="lockBanner" class="banner">The host locked the party. New songs can't be added right now.</div>

  <div class="card">
    <div class="eyebrow" id="nowLabel">Now playing</div>
    <div class="row" style="margin-top:10px">
      <div class="art" id="nowArt"><span>&#9834;</span></div>
      <div class="meta">
        <div class="title" id="nowTitle">Waiting for a song</div>
        <div class="sub" id="nowSub">Search below and add something to the queue.</div>
        <div class="sub" id="nowBy"></div>
      </div>
    </div>
    <div class="progress"><div id="nowBar"></div></div>
    <div class="times"><span id="nowPos">0:00</span><span id="nowDur">0:00</span></div>
    <div class="skip">
      <button id="voteBtn" class="btn ghost small" type="button">Vote to skip</button>
      <span id="voteInfo" class="status" style="margin-left:8px"></span>
    </div>
  </div>

  <div class="card">
    <div class="eyebrow">Your name</div>
    <div style="margin-top:8px"><input id="guestName" class="name" maxlength="24" placeholder="So the host knows who added it"></div>
    <div class="search">
      <input id="q" type="search" placeholder="Search songs" autocomplete="off">
      <button id="searchBtn" class="btn" type="button">Search</button>
    </div>
    <div id="searchMsg" class="msg"></div>
    <ul id="results" class="list"></ul>
  </div>

  <h2>Up next <span class="count" id="queueCount"></span></h2>
  <ul id="queue" class="list"></ul>
  <p id="queueEmpty" class="empty">Nothing queued yet.</p>

  <footer>Only devices on this Wi-Fi can open this page. Added songs join the host's queue.</footer>
</main>
<script>
(function () {
  var base = location.pathname;
  if (base.charAt(base.length - 1) !== '/') base += '/';
  function lsGet(k) { try { return localStorage.getItem(k) || ''; } catch (e) { return ''; } }
  function lsSet(k, v) { try { localStorage.setItem(k, v); } catch (e) {} }
  function randomId() {
    var chars = 'abcdef0123456789';
    var out = '';
    for (var i = 0; i < 24; i++) out += chars.charAt(Math.floor(Math.random() * chars.length));
    return out;
  }
  var guestId = lsGet('nuvio_party_guest');
  if (!guestId) { guestId = randomId(); lsSet('nuvio_party_guest', guestId); }
  var nameInput = document.getElementById('guestName');
  nameInput.value = lsGet('nuvio_party_name');
  nameInput.addEventListener('input', function () { lsSet('nuvio_party_name', nameInput.value); });

  var results = [];
  var busy = false;
  var state = null;
  var els = {
    dot: document.getElementById('dot'),
    status: document.getElementById('status'),
    lockBanner: document.getElementById('lockBanner'),
    nowLabel: document.getElementById('nowLabel'),
    nowArt: document.getElementById('nowArt'),
    nowTitle: document.getElementById('nowTitle'),
    nowSub: document.getElementById('nowSub'),
    nowBy: document.getElementById('nowBy'),
    nowBar: document.getElementById('nowBar'),
    nowPos: document.getElementById('nowPos'),
    nowDur: document.getElementById('nowDur'),
    voteBtn: document.getElementById('voteBtn'),
    voteInfo: document.getElementById('voteInfo'),
    searchMsg: document.getElementById('searchMsg'),
    results: document.getElementById('results'),
    queue: document.getElementById('queue'),
    queueEmpty: document.getElementById('queueEmpty'),
    queueCount: document.getElementById('queueCount'),
    q: document.getElementById('q'),
    searchBtn: document.getElementById('searchBtn')
  };

  function esc(v) {
    return String(v == null ? '' : v)
      .replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;')
      .replace(/"/g, '&quot;').replace(/'/g, '&#39;');
  }
  function fmt(ms) {
    var s = Math.max(0, Math.floor((Number(ms) || 0) / 1000));
    var m = Math.floor(s / 60);
    var r = s % 60;
    return m + ':' + (r < 10 ? '0' : '') + r;
  }
  function artHtml(url) {
    return url ? '<img src="' + esc(url) + '" alt="" loading="lazy">' : '<span>&#9834;</span>';
  }
  function request(url, options) {
    return fetch(url, options).then(function (res) {
      return res.json().catch(function () { return {}; }).then(function (body) {
        return { ok: res.ok, body: body || {} };
      });
    });
  }
  function renderState(s) {
    state = s;
    els.dot.className = 'dot' + (s.locked ? ' locked' : '');
    var bits = [];
    if (s.additions) bits.push(s.additions + ' added');
    if (s.pendingCount) bits.push(s.pendingCount + ' waiting');
    els.status.textContent = (s.device ? 'Host: ' + s.device : 'Connected') + (bits.length ? ' - ' + bits.join(' - ') : '');
    els.lockBanner.className = 'banner' + (s.locked ? ' on' : '');
    if (s.now) {
      els.nowLabel.textContent = s.isPlaying ? 'Now playing' : 'Paused';
      els.nowArt.innerHTML = artHtml(s.now.thumb);
      els.nowTitle.textContent = s.now.title || 'Unknown track';
      els.nowSub.textContent = s.now.artist + (s.now.album ? ' - ' + s.now.album : '');
      els.nowBy.textContent = s.now.addedBy ? 'Added by ' + s.now.addedBy : '';
      var dur = Number(s.durationMs) || 0;
      var pos = Number(s.positionMs) || 0;
      els.nowBar.style.width = (dur > 0 ? Math.max(0, Math.min(100, pos / dur * 100)) : 0) + '%';
      els.nowPos.textContent = fmt(pos);
      els.nowDur.textContent = fmt(dur);
      els.voteBtn.disabled = !!s.voted;
      els.voteBtn.textContent = s.voted ? 'Vote counted' : 'Vote to skip';
      els.voteInfo.textContent = (Number(s.skipVotes) || 0) + '/' + (Number(s.skipVotesNeeded) || 2) + ' votes';
    } else {
      els.nowLabel.textContent = 'Now playing';
      els.nowArt.innerHTML = '<span>&#9834;</span>';
      els.nowTitle.textContent = 'Waiting for a song';
      els.nowSub.textContent = s.locked ? 'The host locked the party.' : 'Search below and add something to the queue.';
      els.nowBy.textContent = '';
      els.nowBar.style.width = '0%';
      els.nowPos.textContent = '0:00';
      els.nowDur.textContent = '0:00';
      els.voteBtn.disabled = true;
      els.voteBtn.textContent = 'Vote to skip';
      els.voteInfo.textContent = '';
    }
    var queue = Array.isArray(s.queue) ? s.queue : [];
    els.queueCount.textContent = queue.length ? String(queue.length) : '';
    els.queueEmpty.style.display = queue.length ? 'none' : '';
    var qhtml = '';
    for (var i = 0; i < queue.length; i++) {
      var t = queue[i];
      qhtml += '<li>' +
        '<div class="art">' + artHtml(t.thumb) + '</div>' +
        '<div class="meta"><div class="title">' + esc(t.title) + '</div>' +
        '<div class="sub">' + esc(t.artist) + (t.addedBy ? ' - added by ' + esc(t.addedBy) : '') + '</div></div>' +
        (t.durationText ? '<span class="dur">' + esc(t.durationText) + '</span>' : '') +
        (t.mine ? '<button class="btn ghost small" type="button" data-remove="' + esc(t.videoId) + '">Remove</button>' : '') +
        '</li>';
    }
    els.queue.innerHTML = qhtml;
  }
  function refresh() {
    return request(base + 'api/state?guestId=' + encodeURIComponent(guestId), { cache: 'no-store' })
      .then(function (r) { if (r.ok) renderState(r.body); })
      .catch(function () {
        els.dot.className = 'dot off';
        els.status.textContent = 'Reconnecting to the host...';
      });
  }
  function addSong(videoId) {
    if (busy) return;
    busy = true;
    els.searchMsg.textContent = 'Adding...';
    request(base + 'api/add', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ videoId: videoId, guestId: guestId, name: nameInput.value.trim() })
    }).then(function (r) {
      var b = r.body || {};
      var messages = {
        added: 'Added to the queue.',
        started: 'Added. It is playing now.',
        pending: 'Sent to the host for approval.',
        duplicate: 'Already in the queue.',
        locked: 'The host locked the party.',
        unknown: 'That song is not available any more.',
        timeout: 'The host did not answer. Try again.',
        error: 'Could not add that song.'
      };
      els.searchMsg.textContent = messages[b.status] || (b.ok ? 'Added.' : 'Could not add that song.');
      refresh();
    }).catch(function () {
      els.searchMsg.textContent = 'Connection lost. Try again.';
    }).then(function () { busy = false; });
  }
  function doSearch() {
    var q = els.q.value.trim();
    if (!q) { els.searchMsg.textContent = 'Type a song or artist first.'; return; }
    els.searchBtn.disabled = true;
    els.searchMsg.textContent = 'Searching...';
    request(base + 'api/search?q=' + encodeURIComponent(q), { cache: 'no-store' })
      .then(function (r) {
        var b = r.body || {};
        results = Array.isArray(b.songs) ? b.songs : [];
        els.searchMsg.textContent = results.length ? '' : 'No songs found.';
        var html = '';
        for (var i = 0; i < results.length; i++) {
          var t = results[i];
          html += '<li>' +
            '<div class="art">' + artHtml(t.thumb) + '</div>' +
            '<div class="meta"><div class="title">' + esc(t.title) + '</div>' +
            '<div class="sub">' + esc(t.artist) + (t.album ? ' - ' + esc(t.album) : '') + '</div></div>' +
            (t.durationText ? '<span class="dur">' + esc(t.durationText) + '</span>' : '') +
            '<button class="btn small" type="button" data-add="' + esc(t.videoId) + '"' + (state && state.locked ? ' disabled' : '') + '>Add</button>' +
            '</li>';
        }
        els.results.innerHTML = html;
      })
      .catch(function () { els.searchMsg.textContent = 'Search failed. Check the connection.'; })
      .then(function () { els.searchBtn.disabled = false; });
  }
  els.searchBtn.addEventListener('click', doSearch);
  els.q.addEventListener('keydown', function (e) { if (e.key === 'Enter') doSearch(); });
  els.results.addEventListener('click', function (e) {
    var btn = e.target.closest('[data-add]');
    if (btn) addSong(btn.getAttribute('data-add'));
  });
  els.queue.addEventListener('click', function (e) {
    var btn = e.target.closest('[data-remove]');
    if (!btn) return;
    btn.disabled = true;
    request(base + 'api/remove', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ videoId: btn.getAttribute('data-remove'), guestId: guestId })
    }).then(function (r) {
      if (r.body && r.body.status === 'not_removable') els.status.textContent = 'That song is already playing.';
      refresh();
    }).catch(function () { refresh(); });
  });
  els.voteBtn.addEventListener('click', function () {
    els.voteBtn.disabled = true;
    request(base + 'api/vote', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ guestId: guestId })
    }).then(function (r) {
      if (r.body && r.body.status === 'no_track') els.voteInfo.textContent = 'Nothing is playing yet.';
      refresh();
    }).catch(function () { refresh(); });
  });
  function loop() {
    refresh().then(function () {
      window.setTimeout(loop, document.hidden ? 8000 : 2000);
    });
  }
  loop();
})();
</script>
</body>
</html>
""".trimIndent()
