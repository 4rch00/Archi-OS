package com.nuvio.tv.music

import android.content.Context
import java.io.File
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.json.JSONObject

/**
 * The Music library inside the setup sync, so it is the same on every device signed in to the same Nuvio account. No
 * YouTube account is needed: music used without one has a section of its own (see [MusicSyncDoc]).
 *
 * This device keeps the whole shared copy in a file. Sending compares it with the account in use here and notes what
 * changed; receiving combines it with the copy that came in and writes the result into this account's stores. Accounts
 * that are not in use here, or not on this device at all, stay in the file and are passed on as they are.
 *
 * Older builds send the first account's songs as two plain lists. What they add is taken in, and the lists are then left
 * out of the setup: with both forms in it a big library goes past what the service takes. Those builds keep the music they
 * have when the lists are gone. A removal made in one is not taken over: its list does not say whether a song was removed
 * or never there.
 */
object MusicLibrarySync {
    const val KEY_DATA = "music_data"
    const val KEY_LIKED = "music_liked"
    const val KEY_PLAYLISTS = "music_playlists"
    private const val TAG_ACCOUNT = "acct"
    private val OLD_KEYS = listOf(KEY_LIKED, KEY_PLAYLISTS)
    val KEYS = setOf(KEY_DATA, KEY_LIKED, KEY_PLAYLISTS)

    private const val PREFS = "nuvio_music_sync"
    private const val FILE = "music_sync.json"
    private const val KEY_DEVICE = "device"
    private const val KEY_JOINED = "joined"
    private const val KEY_USER = "user"
    private const val FILE_OLD = "music_sync_old.json"
    private const val KEY_OFFERED = "offered"

    /** Plays are sent this often at most: the service takes a limited number of saves a day. */
    private const val PLAYS_EVERY_MS = 20 * 60_000L

    /** Whose music the stores here hold. */
    internal data class Who(val slot: String, val key: String, val alt: Set<String> = emptySet(), val weak: Boolean = false)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _changes = MutableStateFlow(0L)

    /** Fires when something to send changed that no store reports by itself. */
    val changes: StateFlow<Long> = _changes.asStateFlow()

    private val _copyOffer = MutableStateFlow(0)

    /** How many songs from before signing in to YouTube the account in use could take over; 0 for nothing to offer. */
    val copyOffer: StateFlow<Int> = _copyOffer.asStateFlow()

    private var doc: MusicSyncDoc? = null
    private var switching = false
    private var fedFor: String? = null
    private var playsSentAt = 0L
    private val playsWaiting = AtomicBoolean(false)

    /** The last copies written or read with their text, so the same music always goes out as the same text. */
    private val texts = ArrayDeque<Pair<String, MusicSyncDoc>>()

    // ---------- what the sync engines call ----------

    fun export(context: Context): Map<String, JSONObject> {
        val app = context.applicationContext
        val who = who(app)
        synchronized(this) {
            val next = holdingLibrary { capture(app, load(app), who) }
            save(app, next)
            feed(app, next, who)
            if (next.sections.isEmpty()) return emptyMap()
            return mapOf(KEY_DATA to entry(encoded(next)))
        }
    }

    /** Whether a synced setup has any music in it. */
    fun hasMusic(data: JSONObject?): Boolean = data != null && docOf(data)?.hasMusic == true

    /** True when [data] has music this device has not taken in, so an otherwise unchanged copy still has to be read. */
    fun needsFirstRead(context: Context, data: JSONObject?): Boolean {
        val app = context.applicationContext
        val incoming = data?.let { docOf(it) } ?: return false
        synchronized(this) {
            val known = load(app)
            return known.merge(incoming) != known || oldOf(data).isNotEmpty()
        }
    }

    /** Puts both sides' music together in [merged], whatever the general rules made of it. */
    internal fun combine(merged: JSONObject, local: JSONObject, remote: JSONObject) {
        val ours = docOf(local)
        val theirs = docOf(remote)
        if (ours == null && theirs == null) return
        val both = (ours ?: MusicSyncDoc()).merge(theirs ?: MusicSyncDoc())
        // The same music keeps the same text, so nobody saves a copy that only differs in how it was packed.
        val text = remote.optJSONObject(KEY_DATA)
        merged.put(KEY_DATA, if (text != null && MusicSyncDoc.isCurrent(text.optString("v")) && both == decoded(text.optString("v"))) JSONObject(text.toString()) else entry(encoded(both)))
        OLD_KEYS.forEach(merged::remove)
    }

    /** Takes in the synced music. True if anything changed here. */
    fun import(context: Context, data: JSONObject): Boolean {
        val app = context.applicationContext
        val who = who(app)
        val incoming = docOf(data) ?: return false
        synchronized(this) {
            val before = load(app)
            var changed = false
            val next = holdingLibrary {
                val known = capture(app, before, who, plays = false)
                val merged = known.merge(incoming)
                val here = who?.takeIf { !switching && currentSlot() == it.slot }
                // An account whose stores do not get this now must not count it as removed there later.
                forgetJoined(app) { key -> (here == null || key != merged.resolve(here.key)) && merged.sections[merged.resolve(key)] != known.sections[key] }
                if (here != null) changed = write(app, merged, here)
                merged
            }
            save(app, next)
            feed(app, next, who, force = true)
            return changed || next != before
        }
    }

    /** The liked songs taken off on any device, for the account in use. */
    fun removedLikes(context: Context): Set<String> {
        val app = context.applicationContext
        val who = who(app) ?: return emptySet()
        synchronized(this) {
            val known = load(app)
            return known.sections[known.resolve(who.key)]?.list(MusicSyncDoc.LIKED).orEmpty().filterValues { !it.live }.keys.toSet()
        }
    }

    /** The Nuvio account in use is [userId]. Another one's music that is not on this device is not passed on to it. */
    fun useNuvioAccount(context: Context, userId: String) {
        val app = context.applicationContext
        synchronized(this) {
            val store = prefs(app)
            val last = store.getString(KEY_USER, null)
            if (last == userId) return
            if (last != null) {
                file(app).delete()
                File(app.filesDir, FILE_OLD).delete()
                doc = null
                fedFor = null
                store.edit().remove(KEY_JOINED).remove(KEY_OFFERED).commit()
            }
            store.edit().putString(KEY_USER, userId).commit()
        }
    }

    /** The next look at this device takes its newest plays along. */
    fun sendPlaysNow() {
        synchronized(this) { playsSentAt = 0L }
    }

    /** A play was counted: it goes out with the next batch. Takes no lock, as the player calls it. */
    internal fun playCounted() {
        if (!playsWaiting.compareAndSet(false, true)) return
        scope.launch {
            delay(PLAYS_EVERY_MS)
            playsWaiting.set(false)
            sendPlaysNow()
            _changes.value++
        }
    }

    // ---------- changing accounts ----------

    /** Called before the stores move to another account: what changed under this one is noted first. */
    internal fun leaving(context: Context, who: Who?) {
        val app = context.applicationContext
        synchronized(this) {
            runCatching { save(app, holdingLibrary { capture(app, load(app), who, plays = true) }) }
            switching = true
        }
    }

    /** Called when the stores hold the next account's music, or stayed where they were. */
    internal fun arrived(context: Context, who: Who?) {
        val app = context.applicationContext
        synchronized(this) {
            switching = false
            runCatching {
                val next = holdingLibrary {
                    capture(app, load(app), who).also { if (who != null && currentSlot() == who.slot) write(app, it, who) }
                }
                save(app, next)
                feed(app, next, who, force = true)
            }
        }
        _changes.value++
    }

    // ---------- music from before signing in ----------

    /** Adds the signed-out songs, playlists, albums and artists to the account in use. The signed-out music stays too. */
    fun copySignedOut(context: Context) {
        val app = context.applicationContext
        val who = who(app) ?: return
        synchronized(this) {
            if (who.key != MusicSyncDoc.SIGNED_OUT && !switching && currentSlot() == who.slot) {
                val next = holdingLibrary {
                    val known = capture(app, load(app), who)
                    withCopy(known, known.resolve(who.key)).also { write(app, it, who) }
                }
                save(app, next)
            }
        }
        declineCopy(app)
        _changes.value++
    }

    private fun withCopy(known: MusicSyncDoc, key: String): MusicSyncDoc {
        val from = known.sections[MusicSyncDoc.SIGNED_OUT] ?: return known
        var to = known.sections[key] ?: SyncSection()
        from.lists.keys.filter { it != MusicSyncDoc.RECENT }.forEach { name ->
            val have = to.list(name)
            val add = from.live(name).filter { have[it.key]?.live != true }
                .associate { (id, item) -> id to SyncItem(maxOf(item.t, (have[id]?.t ?: 0L) + 1L), item.d) }
            to = to.with(name, have + add)
        }
        return MusicSyncDoc(known.sections + (key to to)).normalized()
    }

    /** The question is not asked again for the account in use. */
    fun declineCopy(context: Context) {
        val app = context.applicationContext
        val who = who(app) ?: return
        val store = prefs(app)
        store.edit().putStringSet(KEY_OFFERED, store.getStringSet(KEY_OFFERED, null).orEmpty() + who.key).apply()
        _copyOffer.value = 0
    }

    private fun offer(context: Context, known: MusicSyncDoc, who: Who?) {
        val from = known.sections[MusicSyncDoc.SIGNED_OUT]
        _copyOffer.value = when {
            who == null || from == null || who.key == MusicSyncDoc.SIGNED_OUT -> 0
            who.key in prefs(context).getStringSet(KEY_OFFERED, null).orEmpty() -> 0
            else -> {
                val to = known.sections[known.resolve(who.key)] ?: SyncSection()
                from.lists.keys.filter { it == MusicSyncDoc.LIKED || it.startsWith("songs:") }.sumOf { name ->
                    from.live(name).count { to.list(name)[it.key]?.live != true }
                }
            }
        }
    }

    // ---------- this device's stores -> the shared copy ----------

    private fun joinedMark(who: Who, key: String) = "${who.slot}|$key"

    /** The accounts whose section [which] picks have to take the shared copy in again before anything missing counts as removed. */
    private fun forgetJoined(context: Context, which: (String) -> Boolean) {
        val store = prefs(context)
        val joined = store.getStringSet(KEY_JOINED, null).orEmpty()
        val stay = joined.filterNot { which(it.substringAfter('|')) }.toSet()
        if (stay.size != joined.size) store.edit().putStringSet(KEY_JOINED, stay).commit()
    }

    private fun capture(context: Context, known: MusicSyncDoc, who: Who?, plays: Boolean? = null): MusicSyncDoc {
        if (who == null || switching || currentSlot() != who.slot) return known
        val now = System.currentTimeMillis()
        val key = known.resolve(who.key)
        val joined = joinedMark(who, key) in prefs(context).getStringSet(KEY_JOINED, null).orEmpty()
        var s = known.sections[key] ?: SyncSection(weak = who.weak)
        if (key == who.key && !who.weak) s = s.copy(weak = false)
        s = s.copy(alt = s.alt + who.alt - key)

        fun set(name: String, here: Map<String, JsonElement>?, follow: Boolean = false, newestFirst: Boolean = true) {
            if (here != null) s = s.with(name, MusicSyncDoc.capture(s.list(name), here, now, joined, newestFirst, follow))
        }
        val here = readStores(context)
        set(MusicSyncDoc.LIKED, here.liked?.songs())
        here.playlists?.let { playlists ->
            set(MusicSyncDoc.PLAYLISTS, playlists.associate { it.id to playlistJson(it) }, follow = true)
            playlists.forEach { p ->
                val songs = p.songs.songs()
                set(MusicSyncDoc.songsOf(p.id), songs, newestFirst = false)
                val removedElsewhere = s.list(MusicSyncDoc.songsOf(p.id)).filterValues { !it.live }.keys
                val order = songs.keys.filter { it !in removedElsewhere }
                // Until this device has the other songs of the playlist, its order says nothing about them.
                if (joined || s.live(MusicSyncDoc.songsOf(p.id)).size == order.size) {
                    s = MusicSyncDoc.captureOrder(s, p.id, order, if (joined) now else MusicSyncDoc.SEED)
                }
            }
        }
        set(MusicSyncDoc.ALBUMS, here.albums?.associate { it.browseId to albumJson(it) }, follow = true)
        set(MusicSyncDoc.ARTISTS, here.artists?.associate { it.browseId to artistJson(it) })
        set(MusicSyncDoc.NO_SONGS, here.noSongs?.associate { it.videoId to obj("t" to it.title, "a" to it.artist) })
        set(MusicSyncDoc.NO_ARTISTS, here.noArtists?.associate { it.key to JsonPrimitive(it.name) })
        set(MusicSyncDoc.DISLIKED, here.disliked?.associateWith { JsonPrimitive(1) })

        if (plays ?: (now - playsSentAt >= PLAYS_EVERY_MS)) {
            playsSentAt = now
            val recent = LinkedHashMap(s.list(MusicSyncDoc.RECENT))
            here.recents.filter { it.syncable() && it.addedAt > 0L }.forEach { song ->
                if (song.addedAt > (recent[song.videoId]?.t ?: 0L)) recent[song.videoId] = SyncItem(song.addedAt, songJson(song))
            }
            s = s.with(MusicSyncDoc.RECENT, recent)
            val days = MusicListeningStore.ownDays().associate { it.day to listOf(it.plays.toLong(), it.estimatedMs, it.heardMs) } +
                MusicListeningStore.ownEarlierPlays().let { if (it > 0) mapOf(SyncSection.LEGACY_DAY to listOf(it.toLong())) else emptyMap() }
            s = s.copy(
                plays = MusicSyncDoc.joinPlays(s.plays, MusicListeningStore.ownEvents().sortedWith(compareBy({ it.timeMs }, { it.videoId }))),
                days = if (days.isEmpty()) s.days else s.days + (deviceId(context) to days)
            )
        }
        if (s.lists.isEmpty() && s.plays.isEmpty() && s.days.isEmpty() && key !in known.sections) return known
        if (key == MusicSyncDoc.SIGNED_OUT) noteSignedOutMusic(context)
        return MusicSyncDoc(known.sections + (key to s)).normalized()
    }

    // ---------- the shared copy -> this device's stores ----------

    private fun write(context: Context, known: MusicSyncDoc, who: Who): Boolean {
        val key = known.resolve(who.key)
        val s = known.sections[key]
        var changed = false
        if (s != null) {
            val here = readStores(context)
            val liked = here.liked?.let { list ->
                MusicSyncDoc.apply(s.list(MusicSyncDoc.LIKED), list, { it.syncId() }) { id, item -> songOf(id, item.d) }
            }
            val playlists = here.playlists?.let { list ->
                MusicSyncDoc.apply(s.list(MusicSyncDoc.PLAYLISTS), list, { it.id }) { id, item -> playlistOf(id, item.d) }
                    .map { p -> withSyncedSongs(playlistOf(p.id, s.list(MusicSyncDoc.PLAYLISTS)[p.id]?.d)?.copy(songs = p.songs) ?: p, s) }
            }
            val recents = joinRecents(here.recents, s)
            val albums = here.albums?.let { list ->
                MusicSyncDoc.apply(s.list(MusicSyncDoc.ALBUMS), list, { it.browseId }) { id, item -> albumOf(id, item) }
                    .map { a -> s.list(MusicSyncDoc.ALBUMS)[a.browseId]?.let { albumOf(a.browseId, it) } ?: a }
            }
            val artists = here.artists?.let { list ->
                MusicSyncDoc.apply(s.list(MusicSyncDoc.ARTISTS), list, { it.browseId }) { id, item -> artistOf(id, item) }
            }
            val noSongs = here.noSongs?.let { list ->
                MusicSyncDoc.apply(s.list(MusicSyncDoc.NO_SONGS), list, { it.videoId }) { id, item ->
                    MusicDontRecommendSong(id, item.d.text("t"), item.d.text("a"))
                }
            }
            val noArtists = here.noArtists?.let { list ->
                MusicSyncDoc.apply(s.list(MusicSyncDoc.NO_ARTISTS), list, { it.key }) { id, item ->
                    MusicDontRecommendArtist(id, (item.d as? JsonPrimitive)?.contentOrNull ?: id)
                }
            }
            val disliked = here.disliked?.let { list ->
                val items = s.list(MusicSyncDoc.DISLIKED)
                list.filter { items[it]?.live ?: true }.toSet() + items.filterValues { it.live }.keys
            }
            changed = writeStores(context, who, here, Stores(liked, playlists, recents, albums, artists, noSongs, noArtists, disliked))
        }
        val store = prefs(context)
        val joined = store.getStringSet(KEY_JOINED, null).orEmpty()
        val mark = joinedMark(who, key)
        if (mark !in joined) store.edit().putStringSet(KEY_JOINED, joined + mark).commit()
        return changed
    }

    private fun withSyncedSongs(playlist: StoredPlaylist, s: SyncSection): StoredPlaylist {
        val items = s.list(MusicSyncDoc.songsOf(playlist.id))
        val here = playlist.songs.associateBy { it.videoId }
        val songs = MusicSyncDoc.songOrder(s, playlist.id).mapNotNull { id ->
            here[id] ?: items[id]?.let { item -> songOf(id, item.d)?.copy(addedAt = item.t.takeIf(MusicSyncDoc::isReal) ?: 0L) }
        }
        return playlist.copy(songs = songs + playlist.songs.filter { it.syncId()?.let { id -> id !in items } ?: true })
    }

    private fun joinRecents(here: List<StoredSong>, s: SyncSection): List<StoredSong> {
        val items = s.list(MusicSyncDoc.RECENT)
        val have = here.associateBy { it.videoId }
        val newer = items.filter { (id, item) -> item.live && item.t > (have[id]?.addedAt ?: 0L) }
        if (newer.isEmpty()) return here
        val taken = newer.mapNotNull { (id, item) -> (have[id] ?: songOf(id, item.d))?.copy(addedAt = item.t) }
        val rest = here.filter { it.videoId !in newer }
        val (timed, untimed) = rest.partition { it.addedAt > 0L }
        return (taken + timed).sortedByDescending { it.addedAt } + untimed
    }

    /** Gives the listening stats what the other devices played. */
    private fun feed(context: Context, known: MusicSyncDoc, who: Who?, force: Boolean = false) {
        offer(context, known, who)
        if (who == null || switching || currentSlot() != who.slot) return
        if (!force && fedFor == who.slot) return
        fedFor = who.slot
        val s = known.sections[known.resolve(who.key)] ?: SyncSection()
        val others = s.days.filterKeys { it != deviceId(context) }.values
        val days = HashMap<Long, MusicDayListen>()
        var earlier = 0L
        others.forEach { device ->
            device.forEach { (day, v) ->
                if (day == SyncSection.LEGACY_DAY) earlier += v.getOrElse(0) { 0L } else {
                    val sum = days[day] ?: MusicDayListen(day)
                    // a device that heard nothing it could measure that day still counts with its estimate
                    val estimated = v.getOrElse(1) { 0L }
                    val heard = v.getOrElse(2) { 0L }.takeIf { it > 0L } ?: estimated
                    days[day] = sum.copy(plays = sum.plays + v.getOrElse(0) { 0L }.toInt(), estimatedMs = sum.estimatedMs + estimated, heardMs = sum.heardMs + heard)
                }
            }
        }
        MusicListeningStore.setOthers(who.slot, s.plays, days.values.sortedBy { it.day }, earlier.toInt())
    }

    // ---------- the copy itself ----------

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun file(context: Context) = File(context.filesDir, FILE)

    private fun deviceId(context: Context): String {
        val store = prefs(context)
        return store.getString(KEY_DEVICE, null)
            ?: UUID.randomUUID().toString().take(8).also { store.edit().putString(KEY_DEVICE, it).commit() }
    }

    private fun load(context: Context): MusicSyncDoc = doc ?: run {
        val file = file(context)
        File(context.filesDir, FILE_OLD).delete()
        val text = if (file.exists()) runCatching { file.readText(Charsets.UTF_8) }.getOrNull() else null
        val read = text?.let(::decoded)
        // Without the copy nothing here may count as removed: the first combine is a union again.
        if (read == null) prefs(context).edit().remove(KEY_JOINED).commit()
        (read ?: MusicSyncDoc()).also { doc = it }
    }

    private fun save(context: Context, next: MusicSyncDoc) {
        if (next == doc && file(context).exists()) return
        doc = next
        val file = file(context)
        val temp = File(file.parentFile, file.name + ".tmp")
        runCatching {
            temp.writeText(encoded(next), Charsets.UTF_8)
            if (!temp.renameTo(file)) {
                file.delete()
                check(temp.renameTo(file))
            }
        }
    }

    private fun entry(text: String): JSONObject = JSONObject().put("t", "str").put("v", text)

    /** [next] as text; the same music gives the same text, also when another device packed it. */
    private fun encoded(next: MusicSyncDoc): String = synchronized(texts) {
        texts.firstOrNull { it.second == next }?.first ?: next.encode().also { remember(it, next) }
    }

    private fun decoded(text: String): MusicSyncDoc? = synchronized(texts) {
        texts.firstOrNull { it.first == text }?.second ?: MusicSyncDoc.decode(text)?.also { if (MusicSyncDoc.isCurrent(text)) remember(text, it) }
    }

    private fun remember(text: String, doc: MusicSyncDoc) {
        texts.addFirst(text to doc)
        while (texts.size > 4) texts.removeLast()
    }

    // ---------- the older builds' lists ----------

    private fun oldOf(data: JSONObject): Map<String, JSONObject> =
        OLD_KEYS.mapNotNull { key -> data.optJSONObject(key)?.let { key to it } }.toMap()

    private fun tagOf(data: Map<String, JSONObject>): String =
        data[KEY_LIKED]?.optString(TAG_ACCOUNT).orEmpty().ifBlank { MusicSyncDoc.SIGNED_OUT }

    /** The music in a setup, with what an older build added taken in; null when it has none. */
    internal fun docOf(data: JSONObject): MusicSyncDoc? {
        val now = data.optJSONObject(KEY_DATA)?.optString("v")?.let(::decoded)
        val old = oldOf(data)
        if (old.isEmpty()) return now
        return runCatching {
            withOldLists(now ?: MusicSyncDoc(), tagOf(old), old[KEY_LIKED]?.let(::rows).orEmpty(), old[KEY_PLAYLISTS]?.let(::rows).orEmpty())
        }.getOrNull() ?: now
    }

    private fun rows(entry: JSONObject): List<JsonObject> =
        entry.optString("v").takeIf { it.isNotBlank() }
            ?.let { raw -> Json.parseToJsonElement(raw).jsonArray.map { it.jsonObject } }.orEmpty()

    /** An older list only adds: what this copy already knows, removed or not, stays as it is. */
    private fun withOldLists(doc: MusicSyncDoc, tag: String, liked: List<JsonObject>, playlists: List<JsonObject>): MusicSyncDoc {
        val key = doc.resolve(tag)
        var s = doc.sections[key] ?: SyncSection()
        fun songs(rows: List<JsonObject>) = rows.mapNotNull { o -> o.text("id").ifBlank { null }?.let { it to JsonObject(o - "id") } }.toMap(LinkedHashMap())
        fun add(name: String, here: Map<String, JsonElement>, newestFirst: Boolean) {
            s = s.with(name, MusicSyncDoc.capture(s.list(name), here, 0L, joined = false, newestFirst = newestFirst))
        }
        add(MusicSyncDoc.LIKED, songs(liked), true)
        add(MusicSyncDoc.PLAYLISTS, playlists.filter { it.text("id").isNotBlank() }.associate { it.text("id") to JsonObject(it - "id" - "songs") }, true)
        playlists.filter { s.list(MusicSyncDoc.PLAYLISTS)[it.text("id")]?.live == true }.forEach { p ->
            add(MusicSyncDoc.songsOf(p.text("id")), songs((p["songs"] as? JsonArray).orEmpty().map { it.jsonObject }), false)
        }
        return MusicSyncDoc(doc.sections + (key to s)).normalized()
    }

    // ---------- how each thing is written ----------

    internal class Stores(
        val liked: List<StoredSong>?,
        val playlists: List<StoredPlaylist>?,
        val recents: List<StoredSong>,
        val albums: List<SavedAlbum>?,
        val artists: List<SavedArtist>?,
        val noSongs: List<MusicDontRecommendSong>?,
        val noArtists: List<MusicDontRecommendArtist>?,
        val disliked: Set<String>?,
    )

    private fun StoredSong.syncable() = videoId.isNotBlank() && localUri.isNullOrBlank() && localPath.isNullOrBlank()

    private fun StoredSong.syncId(): String? = videoId.takeIf { syncable() }

    private fun List<StoredSong>.songs(): Map<String, JsonElement> = filter { it.syncable() }.associate { it.videoId to songJson(it) }

    private fun obj(vararg fields: Pair<String, Any?>): JsonObject = JsonObject(
        fields.mapNotNull { (name, value) ->
            when (value) {
                null, "", false -> null
                is String -> name to JsonPrimitive(value)
                is Number -> name to JsonPrimitive(value)
                else -> name to JsonPrimitive(true)
            }
        }.toMap()
    )

    private fun JsonElement?.text(name: String): String = ((this as? JsonObject)?.get(name) as? JsonPrimitive)?.contentOrNull.orEmpty()

    private fun JsonElement?.flag(name: String): Boolean = text(name) == "true"

    internal fun songJson(s: StoredSong): JsonObject = obj(
        "t" to s.title, "a" to s.artist, "d" to durationSeconds(s.durationText), "al" to s.albumName,
        "alid" to s.albumId, "arid" to s.artistId, "v" to s.isVideo
    )

    internal fun songOf(id: String, d: JsonElement?): StoredSong? {
        if (d == null) return null
        return StoredSong(
            videoId = id,
            title = d.text("t").ifBlank { id },
            artist = d.text("a"),
            thumbnailUrl = "https://i.ytimg.com/vi/$id/hqdefault.jpg",
            durationText = d.text("d").toIntOrNull()?.takeIf { it > 0 }?.let { "%d:%02d".format(java.util.Locale.ROOT, it / 60, it % 60) },
            artistId = d.text("arid").ifBlank { null },
            albumId = d.text("alid").ifBlank { null },
            albumName = d.text("al").ifBlank { null },
            isVideo = d.flag("v")
        )
    }

    private fun playlistJson(p: StoredPlaylist): JsonObject = obj(
        "name" to p.name, "createdAt" to p.createdAt, "imp" to p.imported, "src" to p.sourceLabel,
        "mc" to p.matchedCount, "nf" to p.notFoundCount, "stp" to p.importStopped
    )

    private fun playlistOf(id: String, d: JsonElement?): StoredPlaylist? {
        if (d == null) return null
        return StoredPlaylist(
            id = id,
            name = d.text("name").ifBlank { "Playlist" },
            createdAt = d.text("createdAt").toLongOrNull() ?: 0L,
            imported = d.flag("imp"),
            sourceLabel = d.text("src").ifBlank { null },
            matchedCount = d.text("mc").toIntOrNull(),
            notFoundCount = d.text("nf").toIntOrNull(),
            importStopped = d.flag("stp")
        )
    }

    private fun albumJson(a: SavedAlbum): JsonObject =
        obj("t" to a.title, "a" to a.artist, "th" to a.thumbnailUrl, "pl" to a.playlistId, "at" to a.savedAt)

    private fun albumOf(id: String, item: SyncItem): SavedAlbum? {
        val d = item.d ?: return null
        return SavedAlbum(id, d.text("t"), d.text("a"), d.text("th").ifBlank { null }, d.text("pl").ifBlank { null }, d.text("at").toLongOrNull() ?: 0L)
    }

    private fun artistJson(a: SavedArtist): JsonObject = obj("n" to a.name, "th" to a.thumbnailUrl, "at" to a.followedAt)

    private fun artistOf(id: String, item: SyncItem): SavedArtist? {
        val d = item.d ?: return null
        return SavedArtist(id, d.text("n"), d.text("th").ifBlank { null }, d.text("at").toLongOrNull() ?: 0L)
    }

    /** "3:45" or "1:02:03" to seconds. */
    private fun durationSeconds(text: String?): Int? {
        val parts = text?.trim()?.split(':')?.map { it.toIntOrNull() ?: return null } ?: return null
        if (parts.isEmpty() || parts.size > 3) return null
        return parts.fold(0) { acc, n -> acc * 60 + n }.takeIf { it > 0 }
    }

    // ---------- this app's stores ----------
    private fun currentSlot(): String = MusicAccountData.slot.value

    private fun who(context: Context): Who? = MusicAccountRepository.syncWho(context)

    /** Nothing can be added to or taken off the library while [block] compares and writes it. */
    private fun <T> holdingLibrary(block: () -> T): T = MusicLibrary.exclusively(block)

    /** From here on the plain-named stores are the signed-out music's; an account that signs in gets its own. */
    private fun noteSignedOutMusic(context: Context) {
        MusicAccountData.init(context)
        MusicAccountData.keepPlainSignedOut()
    }

    private fun readStores(context: Context): Stores {
        MusicLibrary.init(context)
        MusicSaved.init(context)
        MusicTasteSignals.init(context)
        MusicListeningStore.init(context)
        MusicSettings.init(context)
        return Stores(
            liked = MusicLibrary.liked.value,
            playlists = MusicLibrary.playlists.value,
            recents = MusicLibrary.recents.value,
            albums = MusicSaved.albums.value,
            artists = MusicSaved.artists.value,
            noSongs = MusicTasteSignals.dontRecommendSongs(),
            noArtists = MusicTasteSignals.dontRecommendArtists(),
            disliked = MusicSettings.disliked.value
        )
    }

    private fun writeStores(context: Context, who: Who, here: Stores, next: Stores): Boolean {
        var changed = false
        next.liked?.let { if (MusicLibrary.replaceLiked(who.slot, it)) changed = true }
        next.playlists?.let { if (MusicLibrary.replacePlaylists(who.slot, it)) changed = true }
        if (next.recents != here.recents && MusicLibrary.replaceRecents(next.recents)) changed = true
        next.albums?.takeIf { it != here.albums }?.let { MusicSaved.replaceAlbums(it, who.slot); changed = true }
        next.artists?.takeIf { it != here.artists }?.let { MusicSaved.replaceArtists(it, who.slot); changed = true }
        if (next.noSongs != here.noSongs || next.noArtists != here.noArtists) {
            MusicTasteSignals.replaceDontRecommend(who.slot, next.noSongs.orEmpty(), next.noArtists.orEmpty())
            changed = true
        }
        next.disliked?.takeIf { it != here.disliked }?.let { MusicSettings.replaceDisliked(who.slot, it); changed = true }
        // On disk before the shared copy is: a stop in between must not look like everything new was removed again.
        if (changed) {
            listOf("nuvio_music_library", "nuvio_music_saved", "nuvio_music_taste_signals", "nuvio_music_settings").forEach {
                context.getSharedPreferences(it, Context.MODE_PRIVATE).edit().commit()
            }
        }
        return changed
    }
}
