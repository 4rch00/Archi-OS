package com.nuvio.tv.livetv.data

import android.util.Log
import com.nuvio.tv.core.debrid.DirectDebridPlayableResult
import com.nuvio.tv.core.debrid.DirectDebridResolver
import com.nuvio.tv.core.network.NetworkResult
import com.nuvio.tv.data.local.BadStreamLinks
import com.nuvio.tv.domain.model.AddonStreams
import com.nuvio.tv.domain.model.Meta
import com.nuvio.tv.domain.model.Stream
import com.nuvio.tv.domain.repository.MetaRepository
import com.nuvio.tv.domain.repository.StreamRepository
import com.nuvio.tv.livetv.model.LiveChannel
import com.nuvio.tv.livetv.model.PlaylistSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.URLDecoder
import java.net.URLEncoder
import java.security.MessageDigest

/**
 * Series turned into 24/7 Live TV channels. A series channel's playlist link is a placeholder
 * ([PREFIX] + loop anchor, type and series id): it has no stream of its own. Whoever plays it
 * asks [SeriesSchedule] which episode is on now, then asks the add-ons for that episode's
 * stream ([pick]) and joins in at the loop offset. The episode order is saved beside the
 * channel's playlist file (see [scheduleFile]); several series can share one playlist (the
 * aggregate [AGGREGATE_ID], whose entries are [Entry]s in its `seriesEntries` JSON).
 */
object SeriesChannels {
    private const val PREFIX = "series-ref:"
    private const val CUSTOM_PREFIX = "custom-ref:"
    // Hard cap on waiting for stream add-ons when nothing playable has arrived yet.
    private const val STREAM_WAIT_MS = 20_000L
    // Once a direct link has arrived, give the other add-ons only this long to beat it.
    private const val DIRECT_SETTLE_MS = 3_000L
    // How long playback may wait for subtitle add-ons after a link is already chosen.
    private const val SUBTITLE_AWAIT_MS = 2_000L
    // Caps for the debrid resolving loop: longer when it is the only way to play at all.
    private const val DEBRID_NEEDED_WAIT_MS = 20_000L
    private const val DEBRID_SUBS_WAIT_MS = 6_000L
    private const val META_WAIT_MS = 30_000L
    // A sample or trailer file is never the episode, however good its label sounds.
    private val NON_EPISODE_LABEL = Regex("""\b(sample|trailer)\b""")

    const val AGGREGATE_ID = "nuvio_one_247"
    const val AGGREGATE_NAME = "Nuvio One 24/7"
    private const val MAX_DEBRID_RESOLVES = 8

    fun isRef(url: String?): Boolean = url?.startsWith(PREFIX) == true

    /** Any placeholder 24/7 link (a series channel's or a custom channel's): the player, guide
     *  and recording gates treat both alike, only the schedule behind them differs. */
    fun is24Ref(url: String?): Boolean = isRef(url) || isCustomRef(url)

    /** The series' own id when it has an IMDb one, else the id it was asked by. */
    fun canonicalId(id: String, imdbId: String?): String =
        imdbId?.takeIf { it.startsWith("tt") } ?: id

    fun ref(anchorMs: Long, type: String, seriesId: String): String =
        PREFIX + anchorMs + "/" + enc(type) + "/" + enc(seriesId)

    private fun decode(url: String): Ref? {
        val body = url.removePrefix(PREFIX)
        val parts = body.split("/", limit = 3)
        if (parts.size == 3) {
            val anchor = parts[0].toLongOrNull() ?: return null
            val type = dec(parts[1]).takeIf { it.isNotBlank() } ?: return null
            val id = dec(parts[2]).takeIf { it.isNotBlank() } ?: return null
            return Ref(anchor, type, id)
        }
        val legacy = body.split("|", limit = 3)
        if (legacy.size == 3) {
            val anchor = legacy[0].toLongOrNull() ?: return null
            val type = dec(legacy[1]).takeIf { it.isNotBlank() } ?: return null
            val id = dec(legacy[2]).takeIf { it.isNotBlank() } ?: return null
            return Ref(anchor, type, id)
        }
        val anchorOnly = body.toLongOrNull() ?: return null
        return Ref(anchorOnly, "series", "")
    }

    fun decodeRef(url: String?): Ref? {
        if (url == null || !isRef(url)) return null
        return decode(url)
    }

    /** A build-your-own channel link: [anchorMs] loop start and the custom channel's own id. */
    fun isCustomRef(url: String?): Boolean = url?.startsWith(CUSTOM_PREFIX) == true

    fun customRef(anchorMs: Long, channelId: String): String =
        CUSTOM_PREFIX + anchorMs + "/" + enc(channelId)

    fun decodeCustomRef(url: String?): CustomRef? {
        if (url == null || !isCustomRef(url)) return null
        val parts = url.removePrefix(CUSTOM_PREFIX).split("/", limit = 2)
        if (parts.size != 2) return null
        val anchor = parts[0].toLongOrNull() ?: return null
        val id = dec(parts[1]).takeIf { it.isNotBlank() } ?: return null
        return CustomRef(anchor, id)
    }

    private fun enc(s: String): String =
        URLEncoder.encode(s, "UTF-8").replace("+", "%20")

    private fun dec(s: String): String =
        runCatching { URLDecoder.decode(s, "UTF-8") }.getOrDefault(s)

    /** The deterministic playlist id a series' schedule file is keyed by. */
    fun playlistIdFor(seriesId: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(seriesId.toByteArray(Charsets.UTF_8))
        return "series_" + digest.joinToString("") { it.toInt().and(0xFF).toString(16).padStart(2, '0') }.take(32)
    }

    fun entryIds(pl: PlaylistSource): Set<String> =
        parseEntries(pl.seriesEntries).mapTo(HashSet()) { it.seriesId }

    fun parseEntries(json: String): List<Entry> {
        if (json.isBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(json)
            (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                val id = o.optString("i").trim().takeIf { it.isNotBlank() } ?: return@mapNotNull null
                Entry(
                    seriesId = id,
                    type = o.optString("t").trim().ifBlank { "series" },
                    anchorMs = o.optLong("a", 0L),
                    name = o.optString("n").trim(),
                    poster = o.optString("p").trim()
                )
            }
        }.getOrDefault(emptyList())
    }

    private fun serializeEntries(entries: List<Entry>): String {
        val arr = JSONArray()
        entries.forEach { e ->
            arr.put(
                JSONObject()
                    .put("i", e.seriesId).put("t", e.type).put("a", e.anchorMs)
                    .put("n", e.name).put("p", e.poster)
            )
        }
        return arr.toString()
    }

    fun withEntry(entriesJson: String, entry: Entry): String =
        serializeEntries(parseEntries(entriesJson).filterNot { it.seriesId == entry.seriesId } + entry)

    fun withoutEntries(entriesJson: String, ids: Set<String>): String =
        serializeEntries(parseEntries(entriesJson).filterNot { it.seriesId in ids })

    /** The series' IMDb id from a series channel (its ref, else its key), or null. */
    fun imdbIdFor(channel: LiveChannel): String? {
        val candidate = decodeRef(channel.url)?.seriesId?.takeIf { it.isNotBlank() }
            ?: channel.key.substringAfter("|", "").substringBefore("|")
        return candidate?.substringBefore(':')?.takeIf { it.startsWith("tt") }
    }

    fun scheduleKeyFor(channel: LiveChannel): String {
        decodeCustomRef(channel.url)?.let { return playlistIdFor(it.channelId) }
        val seriesId = decodeRef(channel.url)?.seriesId?.takeIf { it.isNotBlank() }
        return if (seriesId != null) playlistIdFor(seriesId) else channel.sourceId
    }

    /** Schedule keys to try for a channel: its series key first, then its playlist's own id. */
    fun scheduleKeysFor(channel: LiveChannel): List<String> {
        val primary = scheduleKeyFor(channel)
        return if (primary == channel.sourceId) listOf(primary) else listOf(primary, channel.sourceId)
    }

    fun readScheduleFor(filesDir: File, channel: LiveChannel): SeriesSchedule? {
        val keys = scheduleKeysFor(channel)
        val found = keys.firstNotNullOfOrNull { key -> readSchedule(scheduleFile(filesDir, key)) }
        if (found == null) {
            val tried = keys.joinToString { key ->
                val f = scheduleFile(filesDir, key)
                "${f.name} exists=${f.exists()} len=${if (f.exists()) f.length() else -1}"
            }
            Log.w("SeriesChannels", "No schedule read for ${channel.name} (url=${channel.url.take(80)}): $tried")
        }
        return found
    }

    fun scheduleFile(filesDir: File, playlistId: String): File =
        File(File(filesDir, "livetv/playlists"), "${fileNameForId(playlistId)}.series")

    fun writeSchedule(file: File, schedule: SeriesSchedule) {
        file.parentFile?.mkdirs()
        val tmp = File(file.parentFile, file.name + ".tmp")
        try {
            tmp.bufferedWriter(Charsets.UTF_8).use { out ->
                // The language field is always written (even blank): the shuffle flag behind it
                // must stay in its own field, or the reader below mistakes it for the language.
                out.write("${schedule.anchorMs}|${schedule.language}")
                // Shuffle schedules carry their order mode and seed in the header; plain series
                // schedules write the original header so older builds read them unchanged.
                if (schedule.shuffle) out.write("|shuffle|${schedule.seed}")
                out.write("\n")
                for (ep in schedule.episodes) {
                    val cols = mutableListOf(
                        cleanField(ep.videoId),
                        ep.season?.toString() ?: "",
                        ep.episode?.toString() ?: "",
                        ep.durationMs.toString(),
                        cleanField(ep.title)
                    )
                    // Custom-channel items carry their parent title with them (v2 columns); plain
                    // series episodes keep the original five columns.
                    if (ep.parentId.isNotBlank()) {
                        cols += cleanField(ep.parentType)
                        cols += cleanField(ep.parentId)
                        cols += cleanField(ep.parentTitle)
                    }
                    out.write(cols.joinToString("\t"))
                    out.write("\n")
                }
            }
            if (!tmp.renameTo(file)) { tmp.copyTo(file, overwrite = true); tmp.delete() }
        } finally {
            if (tmp.exists()) tmp.delete()
        }
    }

    fun readSchedule(file: File): SeriesSchedule? = runCatching {
        val lines = file.readLines(Charsets.UTF_8)
        val head = lines.firstOrNull()?.trim() ?: return null
        val headParts = head.split("|", limit = 4)
        val anchor = headParts[0].toLongOrNull() ?: return null
        // Headers written before the language field was always emitted put the shuffle flag in
        // the language slot when the language was blank: recognize that shape too.
        val brokenShuffleHeader = headParts.getOrNull(1)?.trim() == "shuffle"
        val language = if (brokenShuffleHeader) "" else headParts.getOrNull(1)?.trim().orEmpty()
        val shuffle = brokenShuffleHeader || headParts.getOrNull(2)?.trim() == "shuffle"
        val seed = (if (brokenShuffleHeader) headParts.getOrNull(2) else headParts.getOrNull(3))
            ?.trim()?.toLongOrNull() ?: 0L
        val episodes = lines.drop(1).mapNotNull { line ->
            val p = line.split("\t", limit = 8)
            if (p.size < 4) return@mapNotNull null
            val duration = p[3].toLongOrNull() ?: return@mapNotNull null
            if (p[0].isBlank() || duration <= 0L) return@mapNotNull null
            SeriesEpisode(
                videoId = p[0],
                season = p.getOrNull(1)?.toIntOrNull(),
                episode = p.getOrNull(2)?.toIntOrNull(),
                title = p.getOrNull(4).orEmpty(),
                durationMs = duration,
                parentType = p.getOrNull(5).orEmpty(),
                parentId = p.getOrNull(6).orEmpty(),
                parentTitle = p.getOrNull(7).orEmpty()
            )
        }
        if (episodes.isEmpty()) {
            Log.w("SeriesChannels", "Schedule ${file.name}: ${lines.size} lines, no episodes parsed (head=${head.take(40)})")
            null
        } else SeriesSchedule(anchor, episodes, language, shuffle, seed)
    }.getOrNull()

    /** A language name or code ("English", "en-US", "español") as a short ISO code, or null. */
    fun normalizeLanguage(raw: String?): String? {
        val s = raw?.trim()?.lowercase()?.takeIf { it.isNotBlank() } ?: return null
        val named = mapOf(
            "english" to "en", "spanish" to "es", "español" to "es", "espanol" to "es",
            "french" to "fr", "français" to "fr", "german" to "de", "deutsch" to "de",
            "italian" to "it", "italiano" to "it", "portuguese" to "pt", "português" to "pt",
            "japanese" to "ja", "korean" to "ko", "chinese" to "zh", "hindi" to "hi",
            "russian" to "ru", "arabic" to "ar", "turkish" to "tr", "polish" to "pl",
            "dutch" to "nl", "swedish" to "sv", "norwegian" to "no", "danish" to "da",
            "finnish" to "fi", "czech" to "cs", "greek" to "el", "hebrew" to "he",
            "thai" to "th", "vietnamese" to "vi", "indonesian" to "id"
        )
        named[s]?.let { return it }
        val code = s.substringBefore('-').substringBefore('_').substringBefore(' ').trim()
        return code.takeIf { it.length in 2..3 && it.all(Char::isLetter) }
    }

    private fun cleanField(s: String): String =
        s.replace('\t', ' ').replace('\n', ' ').replace('\r', ' ')

    /** The episode order from a series' meta, in season/episode order on a loop from [anchorMs]. */
    fun scheduleFromMeta(meta: Meta, anchorMs: Long): SeriesSchedule {
        val episodes = meta.watchableEpisodes()
            .sortedWith(compareBy<com.nuvio.tv.domain.model.Video> { it.season ?: Int.MAX_VALUE }
                .thenBy { it.episode ?: Int.MAX_VALUE })
            .map { video ->
                SeriesEpisode(
                    videoId = video.id,
                    season = video.season,
                    episode = video.episode,
                    title = video.title,
                    durationMs = SeriesSchedule.durationMsOrDefault(video.runtime, meta.runtime)
                )
            }
        return SeriesSchedule(anchorMs, episodes, normalizeLanguage(meta.language).orEmpty())
    }

    /** A series' episode order from its addons' meta, or null when none answers in time. */
    suspend fun fetchSchedule(
        metaRepository: MetaRepository,
        type: String,
        seriesId: String,
        anchorMs: Long
    ): SeriesSchedule? {
        val result = try {
            withTimeoutOrNull(META_WAIT_MS) {
                metaRepository.getMetaFromAllAddons(type, seriesId)
                    .first { it is NetworkResult.Success && it.data.videos.isNotEmpty() }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            null
        }
        val meta = (result as? NetworkResult.Success)?.data ?: run {
            Log.i("SeriesChannels", "fetchSchedule $seriesId: no meta answered in time")
            return null
        }
        val schedule = scheduleFromMeta(meta, anchorMs)
        Log.i(
            "SeriesChannels",
            "fetchSchedule $seriesId: ${schedule.episodes.size} episodes, language=${schedule.language.ifBlank { "unknown" }}"
        )
        return schedule.takeIf { it.episodes.isNotEmpty() }
    }

    fun playlistText(name: String, poster: String?, link: String): String =
        "#EXTM3U\n" + entryText(name, poster, link)

    fun entryText(name: String, poster: String?, link: String): String {
        val logo = poster?.trim()?.replace('"', '\'') ?: ""
        val cleanName = cleanField(name)
        val group = cleanName.replace('"', '\'')
        return "#EXTINF:-1 tvg-logo=\"$logo\" group-title=\"$group\",$cleanName\n$link\n"
    }

    /** A playable link for [episode] now: the [attempt]-th direct stream, resolving debrid ones if needed. */
    suspend fun pick(
        streamRepository: StreamRepository,
        channel: LiveChannel,
        episode: SeriesEpisode,
        attempt: Int = 0,
        debridResolver: DirectDebridResolver? = null,
        subtitleRepository: com.nuvio.tv.domain.repository.SubtitleRepository? = null,
        preferSubtitled: Boolean = true,
        /** Links that already stopped during this episode: used again only when there is nothing else. */
        avoidUrls: Set<String> = emptySet()
    ): Link {
        val ref = decodeRef(channel.url)
        val customRef = decodeCustomRef(channel.url)
        if (ref == null && customRef == null) {
            Log.w("SeriesChannels", "decode failed for ${channel.name}: url=${channel.url.take(64)} len=${channel.url.length}")
            throw SeriesLinkException("This channel's series details are damaged. Update the playlist in Live TV settings.")
        }
        // Custom-channel items carry their own parent title (a film, or one show among many);
        // plain series channels take type and id from the channel link, as before.
        val parentType = episode.parentType.takeIf { it.isNotBlank() } ?: ref?.type ?: "series"
        val parentId = episode.parentId.takeIf { it.isNotBlank() } ?: ref?.seriesId.orEmpty()
        return coroutineScope {
        // Subtitle add-ons are asked in parallel with the stream search (they can be slow):
        // awaited below only when the chosen stream carries none itself.
        val subsDeferred = subtitleRepository?.let { repo ->
            async {
                runCatching {
                    withTimeoutOrNull(30_000L) { repo.getSubtitles(parentType, parentId, episode.videoId) }
                }.getOrNull().orEmpty()
            }
        }
        val expected = if (ref != null && episode.parentTitle.isBlank()) {
            episode.copy(parentTitle = channel.name, parentId = parentId)
        } else episode
        val groups = streamGroups(streamRepository, parentType, expected, forceRefresh = attempt > 0)
        val links = playableLinks(groups, expected, attempt.coerceAtLeast(0), debridResolver, preferSubtitled)
        Log.i(
            "SeriesChannels",
            "pick ${channel.name} ${episode.videoId}: ${links.size} link(s), chosen subs=" +
                (links.firstOrNull()?.subtitles?.size ?: -1) +
                " quality=${links.firstOrNull()?.qualityScore}" +
                " host=" + runCatching { java.net.URL(links.firstOrNull()?.url).host }.getOrNull()
        )
        if (links.isEmpty()) {
            throw SeriesLinkException(
                "${channel.name} has no playable stream for this episode at the moment. " +
                    "Try again later, or open the series and check its streams play there."
            )
        }
        val chosen = choose(links, attempt, avoidUrls)
        // The stream itself carries no subtitles: ask the user's subtitle add-ons for this
        // episode's, so the Subtitles menu has them wherever an add-on offers them. Playback
        // only waits briefly for them; a slow subtitle add-on must not hold up the channel.
        val finalLink = if (chosen.subtitles.isEmpty() && subsDeferred != null) {
            val fetched = withTimeoutOrNull(SUBTITLE_AWAIT_MS) { subsDeferred.await() }
            if (!fetched.isNullOrEmpty()) {
                Log.i("SeriesChannels", "pick ${channel.name} ${episode.videoId}: loaded ${fetched.size} subtitle(s) from add-ons")
                chosen.copy(subtitles = fetched)
            } else {
                if (fetched == null) subsDeferred.cancel()
                Log.i(
                    "SeriesChannels",
                    "pick ${channel.name} ${episode.videoId}: " +
                        if (fetched == null) "subtitle add-ons still busy, starting without them"
                        else "no subtitles from any add-on"
                )
                chosen
            }
        } else {
            // The chosen stream already has subtitles (or none were asked for): the parallel
            // subtitle fetch is not needed, and leaving it running would hold pick() open.
            subsDeferred?.cancel()
            chosen
        }
        finalLink
        }
    }

    /** The best link that hasn't stopped yet, or the [attempt]-th one when none did (or all did). */
    internal fun choose(links: List<Link>, attempt: Int, avoidUrls: Set<String>): Link =
        (if (avoidUrls.isEmpty()) null else links.firstOrNull { it.url !in avoidUrls })
            ?: links[attempt.coerceAtLeast(0) % links.size]

    suspend fun playableLinks(
        groups: List<AddonStreams>,
        episode: SeriesEpisode,
        attempt: Int,
        debridResolver: DirectDebridResolver?,
        preferSubtitled: Boolean = true
    ): List<Link> {
        val candidates = groups.flatMap { it.streams }
        val streams = candidates.mapNotNull { stream ->
            val identity = SeriesPlaybackPolicy.identity(episode, stream)
            if (identity == SeriesPlaybackPolicy.Identity.CONFLICT) null else stream to identity
        }
        if (streams.size != candidates.size) {
            com.nuvio.tv.livetv.model.LiveTvLoadReport.add(
                "24/7 ${episode.videoId}: rejected ${candidates.size - streams.size} conflicting source(s)"
            )
        }
        // PenguPlay-like direct HTTP sources only: their 1080p links come first, then their
        // other HD-or-better (720p/HD, sane 4K) links ahead of unknown/SD ones. Debrid/torrent
        // links and every other stream keep the previous order (subtitled first when preferred,
        // then quality). See resolutionScore.
        val byQuality = compareByDescending<Link> { it.qualityScore }
        val comparator = java.util.Comparator<Link> { a, b ->
            val aHdPreferred = a.hdPreferred && a.qualityScore >= 70
            val bHdPreferred = b.hdPreferred && b.qualityScore >= 70
            var result = bHdPreferred.compareTo(aHdPreferred)
            if (result != 0) return@Comparator result
            if (a.hdPreferred && b.hdPreferred) {
                result = b.qualityScore.compareTo(a.qualityScore)
                if (result != 0) return@Comparator result
                if (preferSubtitled) {
                    result = b.subtitles.isNotEmpty().compareTo(a.subtitles.isNotEmpty())
                    if (result != 0) return@Comparator result
                }
            } else if (preferSubtitled) {
                result = b.subtitles.isNotEmpty().compareTo(a.subtitles.isNotEmpty())
                if (result != 0) return@Comparator result
            }
            b.qualityScore.compareTo(a.qualityScore)
        }
        val ranked = compareByDescending<Pair<Link, SeriesPlaybackPolicy.Identity>> { it.second }
            .thenComparator { a, b -> comparator.compare(a.first, b.first) }
        val direct = streams.mapNotNull { (stream, identity) ->
            stream.toLink(episode.durationMs)?.let { it to identity }
        }.sortedByDescending { it.second }.distinctBy { it.first.url }.sortedWith(ranked)
        val needAttempts = direct.size <= attempt
        val needSubs = preferSubtitled && direct.none { it.first.subtitles.isNotEmpty() }
        val needIdentity = !episode.parentTitle.isBlank() && episode.season != null && episode.episode != null &&
            direct.none { it.second == SeriesPlaybackPolicy.Identity.MATCHING_EPISODE } &&
            streams.any { (stream, identity) ->
                identity == SeriesPlaybackPolicy.Identity.MATCHING_EPISODE &&
                    debridResolver?.shouldResolveToPlayableStream(stream) == true
            }
        if (debridResolver == null || (!needAttempts && !needSubs && !needIdentity)) return direct.map { it.first }
        // Try resolving a source when the direct links lack the requested retry, subtitles,
        // or a positive episode match. Keep the existing time and candidate limits.
        val resolved = mutableListOf<Pair<Link, SeriesPlaybackPolicy.Identity>>()
        // Resolving runs one candidate at a time, so it gets a time cap as well as a count
        // cap: a slow debrid service must not keep the channel loading for minutes.
        withTimeoutOrNull(if (needAttempts || needIdentity) DEBRID_NEEDED_WAIT_MS else DEBRID_SUBS_WAIT_MS) {
            var resolves = 0
            for ((stream, identity) in streams.sortedByDescending { it.second }) {
                if (resolves >= MAX_DEBRID_RESOLVES) break
                if (!needAttempts && needSubs && !needIdentity && resolves >= 3) break
                if (needIdentity && !needAttempts && !needSubs && identity != SeriesPlaybackPolicy.Identity.MATCHING_EPISODE) break
                if (stream.toLink(episode.durationMs) != null) continue
                if (!debridResolver.shouldResolveToPlayableStream(stream)) continue
                resolves++
                val resolvedStream = (debridResolver.resolveToPlayableStream(stream, episode.season, episode.episode)
                    as? DirectDebridPlayableResult.Success)?.stream ?: continue
                val resolvedIdentity = SeriesPlaybackPolicy.identity(episode, resolvedStream)
                if (resolvedIdentity == SeriesPlaybackPolicy.Identity.CONFLICT) continue
                val link = resolvedStream.toLink(episode.durationMs) ?: continue
                if (direct.any { it.first.url == link.url && it.second >= resolvedIdentity }) continue
                val duplicate = resolved.indexOfFirst { it.first.url == link.url }
                if (duplicate < 0 || resolvedIdentity > resolved[duplicate].second) {
                    if (duplicate < 0) resolved += link to resolvedIdentity
                    else resolved[duplicate] = link to resolvedIdentity
                    Log.i(
                        "SeriesChannels",
                        "playableLinks ${episode.videoId}: debrid resolved subs=${link.subtitles.size} host=" +
                            runCatching { java.net.URL(link.url).host }.getOrNull()
                    )
                    if (needIdentity && !needAttempts && !needSubs && resolvedIdentity == SeriesPlaybackPolicy.Identity.MATCHING_EPISODE) break
                    if (needSubs && link.subtitles.isNotEmpty() &&
                        (!needIdentity || resolvedIdentity == SeriesPlaybackPolicy.Identity.MATCHING_EPISODE)
                    ) break
                }
            }
        }
        val orderedResolved = resolved.sortedWith(ranked)
        val preferred = if (needSubs) orderedResolved + direct else direct + orderedResolved
        return preferred.sortedByDescending { it.second }.distinctBy { it.first.url }.map { it.first }
    }

    /** The series' original language from TMDB (by IMDb id), normalized, or null. */
    suspend fun tmdbOriginalLanguage(seriesId: String): String? {
        if (!seriesId.startsWith("tt")) return null
        val apiKey = com.nuvio.tv.BuildConfig.TMDB_API_KEY
        if (apiKey.isBlank()) return null
        val json = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            runCatching {
                val url = java.net.URL(
                    "https://api.themoviedb.org/3/find/$seriesId?api_key=$apiKey&external_source=imdb_id"
                )
                val conn = (url.openConnection() as java.net.HttpURLConnection).apply {
                    connectTimeout = 6_000
                    readTimeout = 8_000
                }
                try {
                    if (conn.responseCode !in 200..299) null
                    else JSONObject(conn.inputStream.use { it.readBytes().toString(Charsets.UTF_8) })
                } finally {
                    conn.disconnect()
                }
            }.getOrNull()
        } ?: return null
        val lang = json.optJSONArray("tv_results")?.optJSONObject(0)?.optString("original_language")
            ?.takeIf { it.isNotBlank() }
            ?: json.optJSONArray("movie_results")?.optJSONObject(0)?.optString("original_language")
                ?.takeIf { it.isNotBlank() }
        return normalizeLanguage(lang)
    }

    private suspend fun streamGroups(
        streamRepository: StreamRepository,
        type: String,
        episode: SeriesEpisode,
        forceRefresh: Boolean
    ): List<AddonStreams> {
        val checkIdentity = episode.parentTitle.isNotBlank() && episode.season != null && episode.episode != null
        fun bestDirectIdentity(groups: List<AddonStreams>): SeriesPlaybackPolicy.Identity {
            var best = SeriesPlaybackPolicy.Identity.CONFLICT
            for (group in groups) for (stream in group.streams) {
                val identity = SeriesPlaybackPolicy.identity(episode, stream)
                if (identity <= best || stream.toLink(episode.durationMs) == null) continue
                if (!checkIdentity || identity == SeriesPlaybackPolicy.Identity.MATCHING_EPISODE) return identity
                best = identity
            }
            return best
        }
        val cached = if (forceRefresh) null else streamRepository.getCachedStreamsFromAllAddons(
            type, episode.videoId, episode.season, episode.episode
        )
        if (cached != null) {
            val best = bestDirectIdentity(cached)
            if (best == SeriesPlaybackPolicy.Identity.MATCHING_EPISODE ||
                !checkIdentity && best != SeriesPlaybackPolicy.Identity.CONFLICT
            ) return cached
        }
        // A list with conflicting or unlabeled links shouldn't be the only answer for a known episode.
        val stale = cached?.any { group ->
            group.streams.any { checkIdentity || !SeriesPlaybackPolicy.accepts(episode, it) }
        } == true
        // Add-ons answer one by one and the full answer only lands when the slowest one
        // finishes, so waiting for all of them leaves the channel spinning. Collect what
        // arrives, start shortly after a preferred link shows up, and keep whatever
        // arrived if the hard wait runs out (the search itself carries on in the background
        // and is cached for the next tune).
        return coroutineScope {
            val latest = java.util.concurrent.atomic.AtomicReference<List<AddonStreams>>(emptyList())
            val failure = java.util.concurrent.atomic.AtomicReference<Throwable?>(null)
            val collector = async {
                try {
                    streamRepository.getStreamsFromAllAddons(
                        type, episode.videoId, episode.season, episode.episode, forceRefresh = forceRefresh || stale
                    ).collect { result ->
                        if (result is NetworkResult.Success) latest.set(result.data)
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (streamFailure: Exception) {
                    failure.set(streamFailure)
                }
            }
            val startedNanos = System.nanoTime()
            var firstDirectNanos: Long? = null
            var checked: List<AddonStreams>? = null
            var directIdentity = SeriesPlaybackPolicy.Identity.CONFLICT
            while (!collector.isCompleted) {
                val nowNanos = System.nanoTime()
                val snapshot = latest.get()
                if (snapshot !== checked) {
                    checked = snapshot
                    directIdentity = bestDirectIdentity(snapshot)
                }
                if (directIdentity != SeriesPlaybackPolicy.Identity.CONFLICT) {
                    val settleMs = if (checkIdentity && directIdentity == SeriesPlaybackPolicy.Identity.UNKNOWN) {
                        DIRECT_SETTLE_MS * 2
                    } else DIRECT_SETTLE_MS
                    val firstDirect = firstDirectNanos
                    if (firstDirect == null) {
                        firstDirectNanos = nowNanos
                    } else if ((nowNanos - firstDirect) / 1_000_000L >= settleMs) {
                        break
                    }
                }
                if ((nowNanos - startedNanos) / 1_000_000L >= STREAM_WAIT_MS) break
                delay(100L)
            }
            collector.cancelAndJoin()
            val groups = latest.get()
            val streamFailure = failure.get()
            if (groups.isEmpty() && cached.isNullOrEmpty() && streamFailure != null) throw streamFailure
            groups.ifEmpty { cached.orEmpty() }
        }
    }

    fun directLinks(groups: List<AddonStreams>, durationMs: Long = 0L): List<Link> =
        groups.flatMap { it.streams }.mapNotNull { it.toLink(durationMs) }.distinctBy { it.url }

    private fun Stream.toLink(durationMs: Long = 0L): Link? {
        // Only a real address counts here. An external-only link is a web page (often a
        // trailer or promo), not something the player can play as the episode, and a link
        // already marked bad on this TV stays out.
        if (BadStreamLinks.isBad(this)) return null
        val link = url?.takeIf { it.startsWith("http://") || it.startsWith("https://") } ?: return null
        val label = listOfNotNull(name, title).joinToString(" ").lowercase()
        if (NON_EPISODE_LABEL.containsMatchIn(label)) return null
        val headers = behaviorHints?.proxyHeaders?.request ?: emptyMap()
        val subs = subtitles.filter { it.url.startsWith("http://") || it.url.startsWith("https://") }
        // PenguPlay-like direct HTTP sources get the HD-first ranking; debrid/torrent links
        // (resolved here or carrying a hash/client resolve) keep the previous ranking.
        val isDebrid = debridResolved || clientResolve != null || !infoHash.isNullOrBlank()
        val hdPreferred = !isDebrid
        return Link(
            link, headers, subs,
            resolutionScore(name, title, description, quality, qualityValue, behaviorHints?.videoSize, durationMs, hdPreferred),
            hdPreferred
        )
    }

    @Volatile private var device4kCache: Boolean? = null

    /** Whether this device has a hardware decoder that actually supports 3840x2160 (HEVC or AVC). */
    fun deviceCanDo4k(): Boolean {
        device4kCache?.let { return it }
        val ok = runCatching {
            val list = android.media.MediaCodecList(android.media.MediaCodecList.REGULAR_CODECS)
            list.codecInfos.any { info ->
                !info.isEncoder && info.supportedTypes.any { type ->
                    (type.equals("video/hevc", true) || type.equals("video/avc", true)) &&
                        runCatching {
                            val vc = info.getCapabilitiesForType(type).videoCapabilities ?: return@runCatching false
                            vc.supportedWidths.upper >= 3840 && vc.supportedHeights.upper >= 2160
                        }.getOrDefault(false)
                }
            }
        }.getOrDefault(false)
        device4kCache = ok
        Log.i("SeriesChannels", "device 4K decode supported: $ok")
        return ok
    }

    /**
     * How welcome a stream's resolution is here. PenguPlay-like direct HTTP sources
     * ([hdPreferred]): 1080p first, then a sane 4K file when the device can actually decode
     * 4K, then 720p/HD, then an oversized/over-bitrate (or undecodable-here) 4K, then unknown,
     * then SD. Debrid/torrent links keep the previous ranking: sane 4K (when decodable),
     * 1080p, explicit 720p, unknown, SD, with an oversized/over-bitrate 4K below 720p.
     * Unknown size/bitrate counts as sane for 4K checks.
     */
    private fun resolutionScore(
        name: String?,
        title: String?,
        description: String?,
        quality: String?,
        qualityValue: Int,
        videoSize: Long?,
        durationMs: Long,
        hdPreferred: Boolean
    ): Int {
        val text = listOfNotNull(name, title, description, quality).joinToString(" ").lowercase()
        val legacyText = listOfNotNull(name, title, description).joinToString(" ").lowercase()
        val sizeOk = videoSize == null || videoSize <= 0L || videoSize <= 8_000_000_000L
        val bitrateOk = if (videoSize != null && videoSize > 0L && durationMs > 0L) {
            videoSize * 8.0 / (durationMs / 1000.0) / 1_000_000.0 <= 25.0
        } else true
        val sane4k = deviceCanDo4k() && sizeOk && bitrateOk
        if (!hdPreferred) {
            val is4k = Regex("""\b2160p\b""").containsMatchIn(legacyText) || Regex("""\b4k\b""").containsMatchIn(legacyText) ||
                Regex("""\buhd\b""").containsMatchIn(legacyText)
            if (is4k) return if (sane4k) 110 else 40
            return when {
                Regex("""\b1080p\b""").containsMatchIn(legacyText) || Regex("""\bfhd\b""").containsMatchIn(legacyText) ||
                    legacyText.contains("full hd") -> 100
                Regex("""\b720p\b""").containsMatchIn(legacyText) -> 60
                Regex("""\b480p\b""").containsMatchIn(legacyText) || Regex("""\bsd\b""").containsMatchIn(legacyText) -> 30
                else -> 50
            }
        }
        val text1080 = Regex("""(?<!\d)1080p""").containsMatchIn(text) ||
            Regex("""\b1080\b""").containsMatchIn(text) || Regex("""\bfhd\b""").containsMatchIn(text) ||
            text.contains("full hd")
        val text4k = Regex("""(?<!\d)2160p""").containsMatchIn(text) || Regex("""\b2160\b""").containsMatchIn(text) ||
            Regex("""\b4k\b""").containsMatchIn(text) || Regex("""\buhd\b""").containsMatchIn(text)
        val text720 = Regex("""(?<!\d)720p""").containsMatchIn(text) ||
            Regex("""\b720\b""").containsMatchIn(text) || Regex("""\bhd\b""").containsMatchIn(text)
        val textSd = Regex("""(?<!\d)480p""").containsMatchIn(text) || Regex("""\b480\b""").containsMatchIn(text) ||
            Regex("""\bsd\b""").containsMatchIn(text)
        // A declared height wins over label guesses; for direct HTTP sources, 1080p outranks 4K.
        return when {
            qualityValue in 900..1799 || (qualityValue <= 0 && text1080) -> 120
            qualityValue >= 1800 || (qualityValue <= 0 && text4k) -> if (sane4k) 110 else 70
            qualityValue in 700..899 || (qualityValue <= 0 && text720) -> 90
            qualityValue in 1..699 || (qualityValue <= 0 && textSd) -> 20
            else -> 40
        }
    }

    fun failureMessage(e: Throwable, channel: LiveChannel): String =
        (e as? SeriesLinkException)?.message
            ?: "${channel.name} couldn't start. ${e.message?.takeIf { it.isNotBlank() } ?: "Try again in a moment."}"

    data class Ref(val anchorMs: Long, val type: String, val seriesId: String)

    /** A build-your-own channel's link parts: loop anchor and the channel definition's id. */
    data class CustomRef(val anchorMs: Long, val channelId: String)

    data class Link(
        val url: String,
        val headers: Map<String, String>,
        /** Subtitles the add-on offered with this stream (empty when it offered none). */
        val subtitles: List<com.nuvio.tv.domain.model.Subtitle> = emptyList(),
        /** Resolution welcome score (direct HTTP: 1080p highest; debrid: see resolutionScore). */
        val qualityScore: Int = 50,
        /** True for PenguPlay-like direct HTTP links (HD-first ranking); false for debrid/torrent. */
        val hdPreferred: Boolean = false
    )

    class SeriesLinkException(message: String) : IOException(message)

    data class Entry(
        val seriesId: String,
        val type: String,
        val anchorMs: Long,
        val name: String,
        val poster: String
    )
}
