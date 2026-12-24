package com.nuvio.app.music

import com.nuvio.app.music.engine.data.model.Song
import com.nuvio.app.music.engine.data.sources.TrackMatcher
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import okhttp3.HttpUrl.Companion.toHttpUrl

/**
 * The only things a source module is ever told about a song, and the only way to build a request to one. Requests
 * are made from this type alone, so nothing else (an account, a token, a cookie, the library, the listening
 * history) can end up in a call to a module.
 */
internal data class MusicSourceQuery(
    val title: String,
    val artist: String,
    val album: String? = null,
    val durationSec: Int? = null,
    /** The song's own id when it is a plain catalogue id; never a local file, WebDAV, Navidrome or add-on key. */
    val videoId: String? = null,
) {
    companion object {
        private const val MAX_FIELD = 200
        private val PlainId = Regex("[A-Za-z0-9_-]{6,20}")

        fun of(song: Song): MusicSourceQuery = MusicSourceQuery(
            title = song.title.trim().take(MAX_FIELD),
            artist = song.artist.trim().take(MAX_FIELD),
            album = song.albumName?.trim()?.take(MAX_FIELD)?.takeIf { it.isNotEmpty() },
            durationSec = TrackMatcher.secondsOf(song.durationText),
            videoId = song.videoId.takeIf { PlainId.matches(it) },
        )
    }
}

/** What a module's own `quality` setting is sent for a stream: the best one, or a lossy one while Data saver is saving. */
internal object MusicModuleSourceQuality {
    private val HiRes = Regex("hi[-_ ]?res|24[-_ ]?bit|max|\\buhd\\b", RegexOption.IGNORE_CASE)
    private val Lossless = Regex("lossless|flac|alac|hi[-_ ]?fi|\\bcd\\b|\\bhd\\b|16[-_ ]?bit", RegexOption.IGNORE_CASE)
    private val High = Regex("high|320|256|normal|standard", RegexOption.IGNORE_CASE)

    fun pick(options: List<String>, saving: Boolean): String {
        if (options.isEmpty()) return if (saving) "HIGH" else "LOSSLESS"
        val hiRes = options.filter { HiRes.containsMatchIn(it) }
        val lossless = options.filter { Lossless.containsMatchIn(it) && it !in hiRes }
        val lossy = options.filter { it !in hiRes && it !in lossless }
        return if (saving) {
            lossy.firstOrNull { High.containsMatchIn(it) } ?: lossy.firstOrNull() ?: lossless.firstOrNull() ?: options.first()
        } else {
            lossless.firstOrNull { !it.contains("auto", ignoreCase = true) } ?: lossless.firstOrNull() ?: hiRes.firstOrNull() ?: options.first()
        }
    }
}

/** Builds the four calls a source module can answer. Query values are percent-encoded by the URL builder. */
internal object MusicModuleSourceRequests {

    fun searchUrl(service: MusicSourceService, query: MusicSourceQuery, searchText: String, quality: String): String {
        val b = service.base.toHttpUrl().newBuilder().addPathSegment("search")
        b.addQueryParameter("q", searchText.take(300))
        addSong(b, query)
        service.defaults.forEach { (key, value) -> b.addQueryParameter(key, value) }
        b.addQueryParameter("quality", quality)
        return b.build().toString()
    }

    fun streamUrl(service: MusicSourceService, trackId: String, quality: String): String {
        val b = service.base.toHttpUrl().newBuilder().addPathSegment("stream").addPathSegment(trackId)
        service.defaults.forEach { (key, value) -> b.addQueryParameter(key, value) }
        b.addQueryParameter("quality", quality)
        return b.build().toString()
    }

    fun lyricsUrl(service: MusicSourceService, query: MusicSourceQuery): String = songCall(service, query, "lyrics")

    fun infoUrl(service: MusicSourceService, query: MusicSourceQuery): String = songCall(service, query, "metadata")

    private fun songCall(service: MusicSourceService, query: MusicSourceQuery, path: String): String {
        val b = service.base.toHttpUrl().newBuilder().addPathSegment(path)
        addSong(b, query)
        service.defaults.forEach { (key, value) -> b.addQueryParameter(key, value) }
        return b.build().toString()
    }

    private fun addSong(b: okhttp3.HttpUrl.Builder, query: MusicSourceQuery) {
        b.addQueryParameter("title", query.title)
        b.addQueryParameter("artist", query.artist)
        query.album?.let { b.addQueryParameter("album", it) }
        query.durationSec?.let { b.addQueryParameter("duration", it.toString()) }
        query.videoId?.let { b.addQueryParameter("videoId", it) }
    }
}

/** What a module said about one stream. */
internal sealed interface MusicStreamAnswer {
    class Got(val stream: MusicAddonStream) : MusicStreamAnswer

    /** Nothing to play from this row: no link, or a protected (DRM) stream. */
    data object None : MusicStreamAnswer

    /** The module gave a link to a site it never declared. */
    class Refused(val failure: MusicSourceFailure, val detail: String) : MusicStreamAnswer
}

/** Lyrics as a module sent them: timed lines (LRC) or plain text. */
internal class MusicLyricsText(val text: String, val synced: Boolean)

/** What a song-info module knows about a song. Every field is optional. */
internal data class MusicSongInfo(
    val album: String? = null,
    val releaseDate: String? = null,
    val genres: List<String> = emptyList(),
    val writers: List<String> = emptyList(),
    val producers: List<String> = emptyList(),
    val label: String? = null,
    val about: String? = null,
    val coverUrl: String? = null,
    val isrc: String? = null,
    /** The modules the facts came from, in the order they were asked. */
    val from: List<String> = emptyList(),
) {
    val isEmpty: Boolean
        get() = album == null && releaseDate == null && genres.isEmpty() && writers.isEmpty() && producers.isEmpty() &&
            label == null && about == null && coverUrl == null && isrc == null

    companion object {
        /** Each fact from the first module that knew it, in the listener's order. */
        fun merge(infos: List<Pair<String, MusicSongInfo>>): MusicSongInfo? {
            if (infos.isEmpty()) return null
            val list = infos.map { it.second }
            val merged = MusicSongInfo(
                album = list.firstNotNullOfOrNull { it.album },
                releaseDate = list.firstNotNullOfOrNull { it.releaseDate },
                genres = list.firstOrNull { it.genres.isNotEmpty() }?.genres.orEmpty(),
                writers = list.firstOrNull { it.writers.isNotEmpty() }?.writers.orEmpty(),
                producers = list.firstOrNull { it.producers.isNotEmpty() }?.producers.orEmpty(),
                label = list.firstNotNullOfOrNull { it.label },
                about = list.firstNotNullOfOrNull { it.about },
                coverUrl = list.firstNotNullOfOrNull { it.coverUrl },
                isrc = list.firstNotNullOfOrNull { it.isrc },
                from = infos.map { it.first },
            )
            return merged.takeIf { !it.isEmpty }
        }
    }
}

/** Reads what a module's service answered. Anything it sends is capped, cleaned and checked against its site list. */
internal object MusicModuleSourceAnswers {
    private const val MAX_ROWS = 80
    private const val MAX_TEXT = 300
    private const val MAX_ID = 512
    private const val MAX_LYRICS = 200_000
    private const val MAX_ABOUT = 2_000
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    private fun parse(body: ByteArray): JsonElement? =
        runCatching { json.parseToJsonElement(body.toString(Charsets.UTF_8).removePrefix("﻿")) }.getOrNull()

    /** A search answer: `{"tracks": [...]}` or a bare list. A link outside the module's sites is dropped from its row. */
    fun tracks(body: ByteArray, service: MusicSourceService): List<MusicAddonTrack> {
        val root = parse(body)
        val rows = (root as? JsonObject)?.get("tracks") as? JsonArray ?: root as? JsonArray ?: return emptyList()
        return rows.take(MAX_ROWS).mapNotNull { element ->
            val t = element as? JsonObject ?: return@mapNotNull null
            val id = t["id"].text()?.takeIf { it.length <= MAX_ID && it != "." && it != ".." } ?: return@mapNotNull null
            val title = t["title"].text()?.take(MAX_TEXT) ?: return@mapNotNull null
            MusicAddonTrack(
                id = id,
                title = title,
                artist = t["artist"].text()?.take(MAX_TEXT).orEmpty(),
                album = t["album"].text()?.take(MAX_TEXT),
                durationSeconds = secondsOf(t["duration"]),
                artworkUrl = allowedLink(service, t["artworkURL"].text() ?: t["albumArtworkURL"].text() ?: t["artwork"].text() ?: t["cover"].text()),
                format = t["format"].text() ?: t["codec"].text(),
                quality = t["audioQuality"].text() ?: t["quality"].text(),
                streamUrl = allowedLink(service, t["streamURL"].text()),
            )
        }.distinctBy { it.id }.toList()
    }

    /** A stream answer: `{"url": ...}`. A protected stream or one without a link is `None`; a link to an undeclared site is refused. */
    fun stream(body: ByteArray, service: MusicSourceService): MusicStreamAnswer {
        val root = parse(body) as? JsonObject ?: return MusicStreamAnswer.Refused(MusicSourceFailure.BAD_ANSWER, "not JSON")
        val encrypted = root["encrypted"] as? JsonPrimitive
        if (encrypted != null) {
            val flagged = encrypted.booleanOrNull ?: (encrypted.contentOrNull?.lowercase() !in setOf(null, "", "false", "none"))
            if (flagged) return MusicStreamAnswer.None
        }
        val link = root["url"].text() ?: root["streamURL"].text() ?: return MusicStreamAnswer.None
        val verdict = MusicModuleHostRules.check(link, service.hosts)
        if (verdict != MusicSourceUrlVerdict.OK) return MusicStreamAnswer.Refused(MusicSourceFailure.BLOCKED_REQUEST, verdict.name)
        return MusicStreamAnswer.Got(
            MusicAddonStream(
                url = link,
                format = root["format"].text() ?: root["codec"].text(),
                quality = root["quality"].text() ?: root["audioQuality"].text(),
                manifest = root["manifest"].text() ?: root["mediaType"].text(),
                mimeType = root["mimeType"].text(),
                sourceName = service.name,
            )
        )
    }

    /** A lyrics answer: timed lyrics first, plain ones when that is all there is, or a plain text body. */
    fun lyrics(body: ByteArray): MusicLyricsText? {
        val raw = body.toString(Charsets.UTF_8).removePrefix("﻿")
        val root = parse(body) as? JsonObject
        if (root == null) {
            // a body that opens with a time mark is timed lyrics, not a JSON list
            val plain = raw.trim().takeIf { it.isNotEmpty() && !it.startsWith("{") && (!it.startsWith("[") || looksTimed(it)) } ?: return null
            return MusicLyricsText(plain.take(MAX_LYRICS), synced = looksTimed(plain))
        }
        root["syncedLyrics"].text()?.let { return MusicLyricsText(it.take(MAX_LYRICS), synced = true) }
        root["lrc"].text()?.let { return MusicLyricsText(it.take(MAX_LYRICS), synced = looksTimed(it)) }
        root["lyrics"].text()?.let { return MusicLyricsText(it.take(MAX_LYRICS), synced = looksTimed(it)) }
        root["plainLyrics"].text()?.let { return MusicLyricsText(it.take(MAX_LYRICS), synced = false) }
        return null
    }

    /** A song-info answer. An answer with nothing in it counts as not knowing the song. */
    fun info(body: ByteArray, service: MusicSourceService): MusicSongInfo? {
        val o = parse(body) as? JsonObject ?: return null
        val info = MusicSongInfo(
            album = o["album"].text()?.take(MAX_TEXT),
            releaseDate = (o["releaseDate"].text() ?: o["released"].text() ?: o["year"].text())?.take(40),
            genres = o["genres"].names(limit = 20, itemMax = 120).ifEmpty { listOfNotNull(o["genre"].text()?.take(120)) },
            writers = o["writers"].names(limit = 40, itemMax = 120),
            producers = o["producers"].names(limit = 40, itemMax = 120),
            label = o["label"].text()?.take(MAX_TEXT),
            about = (o["about"].text() ?: o["description"].text())?.take(MAX_ABOUT),
            coverUrl = allowedLink(
                service,
                o["coverUrl"].text() ?: o["cover"].text() ?: o["artwork"].text() ?: o["artworkURL"].text() ?: o["albumArtworkURL"].text(),
            ),
            isrc = o["isrc"].text()?.take(20),
        )
        return info.takeIf { !it.isEmpty }
    }

    /** A link a module put in an answer, kept only when it passes the module's own site list. */
    private fun allowedLink(service: MusicSourceService, link: String?): String? =
        link?.takeIf { MusicModuleHostRules.check(it, service.hosts) == MusicSourceUrlVerdict.OK }

    private fun looksTimed(text: String): Boolean = TimeStamp.containsMatchIn(text)

    private val TimeStamp = Regex("\\[\\d{1,3}:\\d{2}(?:[.:]\\d{1,3})?]")

    private fun secondsOf(element: JsonElement?): Int? {
        val primitive = element as? JsonPrimitive ?: return null
        val number = primitive.doubleOrNull
        if (number != null) {
            if (!number.isFinite() || number <= 0.0) return null
            val seconds = if (number > 10_000) number / 1000 else number
            return seconds.toInt().takeIf { it > 0 }
        }
        return TrackMatcher.secondsOf(primitive.contentOrNull)
    }
}

/** A search row as a [Song], so [TrackMatcher] can rank it. The row's own id is carried as the song's id. */
internal fun MusicAddonTrack.toMatchSong(): Song = Song(
    videoId = id,
    title = title,
    artist = artist,
    thumbnailUrl = artworkUrl,
    durationText = durationSeconds?.let { seconds ->
        val minutes = seconds / 60
        val rest = seconds % 60
        if (minutes >= 60) "%d:%02d:%02d".format(minutes / 60, minutes % 60, rest) else "%d:%02d".format(minutes, rest)
    },
    albumName = album,
)
