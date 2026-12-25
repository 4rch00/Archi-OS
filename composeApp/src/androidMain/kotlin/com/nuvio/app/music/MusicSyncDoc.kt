package com.nuvio.app.music

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull

/** One thing in a synced list. [t] is when it was last added, changed or removed; a removed one has no [d]. */
internal data class SyncItem(val t: Long, val d: JsonElement?) {
    val live: Boolean get() = d != null
}

/** One account's music. [alt] are weaker names the account may go by on another device; [weak] when its own is one. */
internal data class SyncSection(
    val alt: Set<String> = emptySet(),
    val weak: Boolean = false,
    /** List name -> item id -> item, see [MusicSyncDoc]. */
    val lists: Map<String, Map<String, SyncItem>> = emptyMap(),
    /** Counted plays from every device, oldest first. */
    val plays: List<MusicListenEvent> = emptyList(),
    /** Device -> day number -> plays, estimated ms, heard ms. Day [LEGACY_DAY] holds plays from before days were kept. */
    val days: Map<String, Map<Long, List<Long>>> = emptyMap(),
) {
    fun list(name: String): Map<String, SyncItem> = lists[name].orEmpty()

    fun live(name: String): List<Map.Entry<String, SyncItem>> = list(name).entries.filter { it.value.live }

    fun with(name: String, items: Map<String, SyncItem>): SyncSection =
        copy(lists = if (items.isEmpty()) lists - name else lists + (name to items))

    companion object {
        const val LEGACY_DAY = -1L
    }
}

/**
 * The music one Nuvio account shares between its devices: a section per YouTube account, and [SIGNED_OUT] for music
 * used without one. Phone and TV keep the same form.
 *
 * Two copies combine without knowing what either looked like before: every item carries the time it last changed and the
 * later one wins, a removal stays as an item without data, and a play is known by its time and song, so none counts
 * twice. Combining is the same in either order and changes nothing the second time.
 */
internal data class MusicSyncDoc(val sections: Map<String, SyncSection> = emptyMap()) {

    /** The section the account [key] uses: its own, or the one it is folded into. */
    fun resolve(key: String): String =
        if (key in sections) key else sections.entries.filter { key in it.value.alt }.map { it.key }.singleOrNull() ?: key

    val hasMusic: Boolean
        get() = sections.values.any { s -> s.plays.isNotEmpty() || s.lists.values.any { list -> list.values.any { it.live } } }

    fun merge(other: MusicSyncDoc): MusicSyncDoc = MusicSyncDoc(
        (sections.keys + other.sections.keys).associateWith { key ->
            val a = sections[key]
            val b = other.sections[key]
            if (a != null && b != null) join(a, b) else a ?: b!!
        }
    ).normalized()

    fun normalized(): MusicSyncDoc {
        val out = LinkedHashMap(sections)
        // an account one device knows only by name is the one that another device knows by its address
        for ((key, section) in sections) {
            if (!section.weak) continue
            val owner = sections.entries.filter { !it.value.weak && key in it.value.alt }.map { it.key }.singleOrNull() ?: continue
            out[owner] = join(out.getValue(owner), section.copy(weak = false))
            out.remove(key)
        }
        return MusicSyncDoc(out.mapValues { tidy(it.value) })
    }

    fun encode(): String = PREFIX + pack(toJson().toString())

    /** What is in more than one place (a song liked by two accounts, or also in a playlist) is written once, in "shared". */
    fun toJson(): JsonObject {
        val seen = HashSet<JsonElement>()
        val twice = HashSet<JsonElement>()
        sections.values.forEach { s -> s.lists.values.forEach { items -> items.values.forEach { item ->
            val d = item.d
            if (d is JsonObject && !seen.add(d)) twice += d
        } } }
        val shared = twice.sortedBy { it.toString() }
        val index = shared.withIndex().associate { it.value to it.index }
        return JsonObject(
            mapOf(
                "version" to JsonPrimitive(2),
                "shared" to JsonArray(shared),
                "sections" to JsonObject(sections.toSortedMap().mapValues { sectionJson(it.value, index) })
            )
        )
    }

    companion object {
        const val SIGNED_OUT = "none"
        const val LIKED = "liked"
        const val PLAYLISTS = "playlists"
        const val ORDER = "order"
        const val ALBUMS = "albums"
        const val ARTISTS = "artists"
        const val RECENT = "recent"
        const val NO_SONGS = "noSongs"
        const val NO_ARTISTS = "noArtists"
        const val DISLIKED = "disliked"
        private const val SONGS_OF = "songs:"

        /** Items that were here before their times were kept count from this moment, so any real change is later. */
        const val SEED = 1_000_000_000_000L
        private const val SEED_END = SEED + 1_000_000_000L
        private const val PREFIX = "gz2:"

        /** The form from before "shared". */
        private const val PREFIX_1 = "gz1:"
        private const val MAX_RECENT = 100
        private const val MAX_REMOVED = 3_000
        private const val MAX_PLAYS = 6_000

        /** This many items missing at once with nothing left is a lost store, not somebody removing them one by one. */
        private const val LOST_STORE = 20

        fun songsOf(playlistId: String) = SONGS_OF + playlistId

        /** Whether [t] is a real time rather than one given to what was already here. */
        fun isReal(t: Long): Boolean = t > SEED_END

        fun decode(text: String?): MusicSyncDoc? = runCatching {
            val raw = text?.takeIf { it.isNotBlank() } ?: return null
            val packed = raw.startsWith(PREFIX) || raw.startsWith(PREFIX_1)
            val root = Json.parseToJsonElement(if (packed) unpack(raw.substringAfter(':')) else raw).jsonObject
            val shared = (root["shared"] as? JsonArray).orEmpty()
            MusicSyncDoc(root.getValue("sections").jsonObject.mapValues { sectionOf(it.value.jsonObject, shared) })
        }.getOrNull()

        /** Whether [text] is in the form written now; an older one is written anew rather than passed on. */
        fun isCurrent(text: String): Boolean = text.startsWith(PREFIX)

        private fun later(a: SyncItem, b: SyncItem): SyncItem = when {
            a.t != b.t -> if (a.t > b.t) a else b
            a == b -> a
            // the same moment on both: any rule does, as long as every device picks the same
            else -> if (a.d.toString() >= b.d.toString()) a else b
        }

        private fun join(a: SyncSection, b: SyncSection): SyncSection = SyncSection(
            alt = a.alt + b.alt,
            weak = a.weak && b.weak,
            lists = (a.lists.keys + b.lists.keys).associateWith { name ->
                val out = LinkedHashMap(a.list(name))
                b.list(name).forEach { (id, item) -> out[id] = out[id]?.let { later(it, item) } ?: item }
                out
            },
            plays = joinPlays(a.plays, b.plays),
            days = (a.days.keys + b.days.keys).associateWith { device ->
                val x = a.days[device].orEmpty()
                val y = b.days[device].orEmpty()
                (x.keys + y.keys).associateWith { day ->
                    val p = x[day].orEmpty()
                    val q = y[day].orEmpty()
                    List(maxOf(p.size, q.size)) { maxOf(p.getOrElse(it) { 0L }, q.getOrElse(it) { 0L }) }
                }
            }
        )

        fun joinPlays(a: List<MusicListenEvent>, b: List<MusicListenEvent>): List<MusicListenEvent> {
            if (a.isEmpty()) return b
            if (b.isEmpty() || a == b) return a
            val out = HashMap<Pair<Long, String>, MusicListenEvent>()
            (a + b).forEach { play ->
                val key = play.timeMs to play.videoId
                val have = out[key]
                if (have == null || PLAY_ORDER.compare(play, have) > 0) out[key] = play
            }
            return out.values.sortedWith(compareBy({ it.timeMs }, { it.videoId }))
        }

        private val PLAY_ORDER = compareBy<MusicListenEvent>({ it.heardMs }, { it.title }, { it.artist })

        /** Drops what nobody needs any more. It depends on the content alone, so every device drops the same. */
        private fun tidy(section: SyncSection): SyncSection {
            val playlists = section.live(PLAYLISTS).mapTo(HashSet()) { it.key }
            val lists = section.lists.mapNotNull { (name, items) ->
                val kept = when {
                    name.startsWith(SONGS_OF) -> if (name.removePrefix(SONGS_OF) in playlists) items else return@mapNotNull null
                    name == ORDER -> items.filterKeys { it in playlists }
                    name == RECENT -> newest(items, MAX_RECENT)
                    else -> items
                }
                val removed = kept.filterValues { !it.live }
                val trimmed = if (removed.size <= MAX_REMOVED) kept else {
                    val stay = newest(removed, MAX_REMOVED).keys
                    kept.filter { it.value.live || it.key in stay }
                }
                if (trimmed.isEmpty()) null else name to trimmed
            }.toMap()
            // a song's name comes from its newest play, as each one is written once
            val names = HashMap<String, MusicListenEvent>()
            val plays = section.plays.takeLast(MAX_PLAYS)
            plays.forEach { names[it.videoId] = it }
            return section.copy(
                lists = lists,
                plays = plays.map { p -> names.getValue(p.videoId).let { if (it.title == p.title && it.artist == p.artist) p else p.copy(title = it.title, artist = it.artist) } }
            )
        }

        private fun newest(items: Map<String, SyncItem>, count: Int): Map<String, SyncItem> =
            if (items.size <= count) items
            else items.entries.sortedWith(compareByDescending<Map.Entry<String, SyncItem>> { it.value.t }.thenBy { it.key })
                .take(count).associate { it.key to it.value }

        /**
         * [known] brought up to date with [here], what this device's own list holds now, in its order.
         *
         * [joined] is false until this device has taken the synced list in once: until then what is missing here was never
         * here, so it is no removal. [newestFirst] says which end of the list new items go. [follow] also takes over changed
         * data; without it an item stays as it was first written, as devices know different details of the same song.
         */
        fun capture(
            known: Map<String, SyncItem>,
            here: Map<String, JsonElement>,
            now: Long,
            joined: Boolean,
            newestFirst: Boolean = true,
            follow: Boolean = false,
        ): Map<String, SyncItem> {
            val out = LinkedHashMap(known)
            val fresh = here.keys.filter { known[it]?.live != true }
            fresh.forEachIndexed { index, id ->
                val old = known[id]
                val offset = (if (newestFirst) fresh.size - index else index).toLong()
                when {
                    joined -> out[id] = SyncItem(maxOf(now + offset - if (newestFirst) fresh.size else 0, (old?.t ?: 0L) + 1L), here.getValue(id))
                    old == null -> out[id] = SyncItem(SEED + offset, here.getValue(id))
                    // removed on another device before this one joined: it stays removed
                    else -> Unit
                }
            }
            if (!joined) return out
            if (follow) here.forEach { (id, data) ->
                val old = known[id]
                if (old != null && old.live && old.d.toString() != data.toString()) out[id] = SyncItem(maxOf(now, old.t + 1L), data)
            }
            val gone = known.filter { (id, item) -> item.live && id !in here }
            if (here.isEmpty() && gone.size >= LOST_STORE) return out
            gone.forEach { (id, item) -> out[id] = SyncItem(maxOf(now, item.t + 1L), null) }
            return out
        }

        /**
         * [here], this device's own list, made to match [items]: what was removed goes, what is new comes in, and what stays
         * keeps its place and the details known here. New items go in front, ones without a real time at the end.
         */
        fun <T> apply(
            items: Map<String, SyncItem>,
            here: List<T>,
            idOf: (T) -> String?,
            make: (String, SyncItem) -> T?,
        ): List<T> {
            val have = here.mapNotNullTo(HashSet()) { idOf(it) }
            val added = items.entries.filter { it.value.live && it.key !in have }
                .sortedWith(compareByDescending<Map.Entry<String, SyncItem>> { it.value.t }.thenBy { it.key })
            val (front, back) = added.partition { isReal(it.value.t) }
            // without an id it is something only this device can have; without an item it was added just now
            val kept = here.filter { item -> idOf(item)?.let { items[it]?.live } ?: true }
            return front.mapNotNull { make(it.key, it.value) } + kept + back.mapNotNull { make(it.key, it.value) }
        }

        /** The song ids of a playlist in order: as last arranged by hand, then by when each was added. */
        fun songOrder(section: SyncSection, playlistId: String): List<String> {
            val songs = section.live(songsOf(playlistId)).sortedWith(compareBy({ it.value.t }, { it.key })).map { it.key }
            val arranged = (section.list(ORDER)[playlistId]?.d as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
                ?: return songs
            val live = songs.toHashSet()
            val first = arranged.filterTo(LinkedHashSet()) { it in live }
            return first.toList() + songs.filter { it !in first }
        }

        /** Notes [here] as playlist [playlistId]'s order when it is not the one that follows from its songs. */
        fun captureOrder(section: SyncSection, playlistId: String, here: List<String>, now: Long): SyncSection {
            if (songOrder(section, playlistId) == here) return section
            val old = section.list(ORDER)[playlistId]
            return section.with(
                ORDER,
                section.list(ORDER) + (playlistId to SyncItem(maxOf(now, (old?.t ?: 0L) + 1L), JsonArray(here.map(::JsonPrimitive))))
            )
        }

        // ---------- writing it down ----------

        private fun sectionJson(s: SyncSection, shared: Map<JsonElement, Int>): JsonObject {
            val out = LinkedHashMap<String, JsonElement>()
            if (s.alt.isNotEmpty()) out["alt"] = JsonArray(s.alt.sorted().map(::JsonPrimitive))
            if (s.weak) out["weak"] = JsonPrimitive(true)
            out["lists"] = JsonObject(s.lists.toSortedMap().mapValues { (_, items) ->
                JsonObject(items.toSortedMap().mapValues { (_, item) ->
                    val t = "t" to JsonPrimitive(item.t)
                    val at = item.d?.let(shared::get)
                    JsonObject(if (item.d == null) mapOf(t) else if (at != null) mapOf(t, "r" to JsonPrimitive(at)) else mapOf(t, "d" to item.d))
                })
            })
            if (s.plays.isNotEmpty()) {
                // each song is named once and its plays point at it
                val songs = LinkedHashMap<String, MusicListenEvent>()
                s.plays.forEach { songs[it.videoId] = it }
                val ids = songs.keys.sorted()
                val index = ids.withIndex().associate { it.value to it.index }
                out["songs"] = JsonArray(ids.map { id -> songs.getValue(id).let { JsonArray(listOf(id, it.artist, it.title).map(::JsonPrimitive)) } })
                out["plays"] = JsonArray(s.plays.map { JsonArray(listOf(it.timeMs, index.getValue(it.videoId).toLong(), it.heardMs).map(::JsonPrimitive)) })
            }
            if (s.days.isNotEmpty()) out["days"] = JsonObject(s.days.toSortedMap().mapValues { (_, days) ->
                JsonObject(days.toSortedMap().entries.associate { (day, v) -> day.toString() to JsonArray(v.map(::JsonPrimitive)) })
            })
            return JsonObject(out)
        }

        private fun sectionOf(o: JsonObject, shared: List<JsonElement>): SyncSection {
            val songs = (o["songs"] as? JsonArray)?.map { row -> row.jsonArray.map { it.jsonPrimitive.content } }.orEmpty()
            return SyncSection(
                alt = (o["alt"] as? JsonArray)?.mapTo(LinkedHashSet()) { it.jsonPrimitive.content }.orEmpty(),
                weak = o["weak"]?.jsonPrimitive?.content == "true",
                lists = (o["lists"] as? JsonObject).orEmpty().mapValues { (_, items) ->
                    items.jsonObject.mapValues { (_, item) ->
                        // a number that points nowhere is a damaged copy, not a removed song
                        val at = item.jsonObject["r"]?.jsonPrimitive?.longOrNull?.let { shared[it.toInt()] }
                        SyncItem(item.jsonObject["t"]?.jsonPrimitive?.longOrNull ?: 0L, at ?: item.jsonObject["d"]?.takeIf { it !is JsonNull })
                    }
                },
                plays = (o["plays"] as? JsonArray)?.mapNotNull { row ->
                    val v = row.jsonArray.map { it.jsonPrimitive.longOrNull ?: return@mapNotNull null }
                    val song = songs.getOrNull(v[1].toInt()) ?: return@mapNotNull null
                    MusicListenEvent(v[0], song[0], song[1], song[2], v[2])
                }.orEmpty(),
                days = (o["days"] as? JsonObject).orEmpty().mapValues { (_, days) ->
                    days.jsonObject.entries.associate { (day, v) -> day.toLong() to v.jsonArray.map { it.jsonPrimitive.longOrNull ?: 0L } }
                }
            )
        }

        @OptIn(ExperimentalEncodingApi::class)
        private fun pack(text: String): String {
            val bytes = ByteArrayOutputStream()
            (object : GZIPOutputStream(bytes) { init { def.setLevel(java.util.zip.Deflater.BEST_COMPRESSION) } }).use { it.write(text.toByteArray(Charsets.UTF_8)) }
            return Base64.UrlSafe.encode(bytes.toByteArray())
        }

        @OptIn(ExperimentalEncodingApi::class)
        private fun unpack(text: String): String =
            GZIPInputStream(ByteArrayInputStream(Base64.UrlSafe.decode(text))).use { it.readBytes().toString(Charsets.UTF_8) }
    }
}
