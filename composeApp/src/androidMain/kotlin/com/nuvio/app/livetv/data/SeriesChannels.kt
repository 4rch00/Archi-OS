package com.nuvio.app.livetv.data

import android.content.Context
import android.util.Log
import com.nuvio.app.core.ui.NuvioToastController
import com.nuvio.app.features.addons.AddonRepository
import com.nuvio.app.features.addons.enabledAddons
import com.nuvio.app.features.details.MetaDetails
import com.nuvio.app.features.details.MetaDetailsRepository
import com.nuvio.app.features.livetv.LiveTvPlayRequest
import com.nuvio.app.features.livetv.VodNextEpisode
import com.nuvio.app.features.home.MetaPreview
import com.nuvio.app.features.player.SubtitleRepository
import com.nuvio.app.features.profiles.ProfileRepository
import com.nuvio.app.features.servers.ServerStreams
import com.nuvio.app.features.streams.InstalledStreamAddonTarget
import com.nuvio.app.features.streams.StreamItem
import com.nuvio.app.features.streams.StreamLoadCompletion
import com.nuvio.app.features.streams.StreamSearchSessions
import com.nuvio.app.features.streams.StreamSearchTargets
import com.nuvio.app.features.streams.StreamSubtitle
import com.nuvio.app.features.streams.streamAddonInstanceId
import com.nuvio.app.features.streams.supportsStream
import com.nuvio.app.livetv.LiveTv
import com.nuvio.app.livetv.model.LiveChannel
import com.nuvio.app.livetv.model.PlaylistSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.live_tv_series_channel_added_notice
import nuvio.composeapp.generated.resources.live_tv_series_channel_failed_notice
import nuvio.composeapp.generated.resources.live_tv_series_channel_no_episodes
import nuvio.composeapp.generated.resources.live_tv_series_channel_no_stream
import nuvio.composeapp.generated.resources.live_tv_series_channel_removed_notice
import nuvio.composeapp.generated.resources.live_tv_series_channel_start_failed
import org.jetbrains.compose.resources.getString
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.URLDecoder
import java.net.URLEncoder
import java.security.MessageDigest

/**
 * Series turned into 24/7 Live TV channels, as on TV. A series channel's playlist link is a
 * placeholder ([PREFIX] + loop anchor, type and series id): it has no stream of its own. Whoever
 * plays it asks [SeriesSchedule] which episode is on now, then asks the add-ons for that
 * episode's stream ([pick]) and joins in at the loop offset. The episode order is saved beside
 * the channel's playlist file (see [scheduleFile]); several series can share one playlist (the
 * aggregate [AGGREGATE_ID], whose entries are [Entry]s in its `seriesEntries` JSON).
 *
 * Mobile differences from TV: streams are asked through the shared stream search sessions
 * (add-ons and servers; plugin scrapers and debrid resolving are not used yet), and playback is
 * handed to the common player as a VOD request for the current episode (with the next slot as
 * its next-episode card) instead of TV's own playback controller — so there is no seek clamp to
 * the live playout point yet.
 */
object SeriesChannels {
    private const val PREFIX = "series-ref:"
    private const val CUSTOM_PREFIX = "custom-ref:"
    private const val STREAM_WAIT_MS = 20_000L
    private const val META_WAIT_MS = 30_000L

    const val AGGREGATE_ID = "nuvio_one_247"
    const val AGGREGATE_NAME = "Nuvio One 24/7"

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
        File(File(filesDir, "livetv/playlists"), "$playlistId.series")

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
    fun scheduleFromMeta(meta: MetaDetails, anchorMs: Long): SeriesSchedule {
        val episodes = meta.videos
            .filter { it.available && it.id.isNotBlank() }
            .sortedWith(compareBy<com.nuvio.app.features.details.MetaVideo> { it.season ?: Int.MAX_VALUE }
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
        type: String,
        seriesId: String,
        anchorMs: Long
    ): SeriesSchedule? {
        val meta = try {
            withTimeoutOrNull(META_WAIT_MS) {
                MetaDetailsRepository.fetch(type = type, id = seriesId)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            null
        } ?: run {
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

    /**
     * Resolves a series-channel play request to the episode on now: reads (or fetches) the
     * schedule, picks its stream and the next slot's, and joins in at the loop offset. Returns
     * the request unchanged when it is not a series channel, or null (after a toast) when the
     * channel cannot play right now. Wired into LiveTvHost.seriesResolve.
     */
    suspend fun resolve(context: Context, request: LiveTvPlayRequest): LiveTvPlayRequest? {
        if (!is24Ref(request.url)) return request
        fun fail(message: String): LiveTvPlayRequest? {
            NuvioToastController.show(message)
            return null
        }
        val live = LiveTv.get(context)
        val channel = live.store.displayChannels.value.firstOrNull { it.key == request.channelKey }
            ?: live.store.displayChannels.value.firstOrNull { it.url == request.url }
            ?: return fail(getString(Res.string.live_tv_series_channel_start_failed, request.title))
        val ref = decodeRef(channel.url)
        val customRef = decodeCustomRef(channel.url)
        if (ref == null && customRef == null) {
            return fail(getString(Res.string.live_tv_series_channel_start_failed, channel.name))
        }
        val filesDir = context.filesDir
        var schedule = live.repository.seriesScheduleFor(channel) ?: readScheduleFor(filesDir, channel)
        if (schedule == null && customRef != null) {
            // Missing schedule file (fresh device from sync): rebuild it from the definition.
            schedule = CustomChannels.loadAll(filesDir)
                .firstOrNull { it.id == customRef.channelId }
                ?.let { def -> CustomChannels.scheduleFor(def) }
                ?.also { rebuilt -> writeSchedule(scheduleFile(filesDir, scheduleKeyFor(channel)), rebuilt) }
        }
        if (schedule == null && ref != null) {
            schedule = fetchSchedule(ref.type, ref.seriesId, ref.anchorMs)?.also { fetched ->
                writeSchedule(scheduleFile(filesDir, scheduleKeyFor(channel)), fetched)
            }
        }
        if (schedule == null) {
            return fail(getString(Res.string.live_tv_series_channel_no_stream, channel.name))
        }
        var currentSlot = schedule.at(System.currentTimeMillis())
            ?: return fail(getString(Res.string.live_tv_series_channel_start_failed, channel.name))
        var link: Link? = null
        // Custom channels skip dead entries instead of dying on them: walk forward through
        // the loop (a couple of slots) until something playable answers.
        val maxAttempts = if (customRef != null) 3 else 1
        var attempts = 0
        while (link == null && attempts++ < maxAttempts) {
            link = runCatching { pick(channel, currentSlot.episode) }.getOrNull()
            if (link == null && attempts < maxAttempts) {
                val next = schedule.at(currentSlot.startsMs + currentSlot.episode.durationMs) ?: break
                if (next.startsMs == currentSlot.startsMs) break
                currentSlot = next
            }
        }
        if (link == null) {
            return fail(getString(Res.string.live_tv_series_channel_no_stream, channel.name))
        }
        val episode = currentSlot.episode
        val nextEpisode = if (schedule.episodes.size > 1) {
            schedule.at(currentSlot.startsMs + episode.durationMs)?.episode
        } else null
        val nextLink = nextEpisode?.let { ep -> runCatching { pick(channel, ep) }.getOrNull() }
        return request.copy(
            url = link.url,
            headers = link.headers,
            startPositionMs = currentSlot.offsetMs,
            catchup = false,
            vod = true,
            vodSeriesTitle = channel.name,
            vodSeriesPoster = channel.logo,
            vodSeason = episode.season,
            vodEpisode = episode.episode,
            vodEpisodeCount = schedule.episodes.size,
            vodEpisodeTitle = episode.title.takeIf { it.isNotBlank() },
            vodNext = if (nextEpisode != null && nextLink != null) {
                VodNextEpisode(
                    url = nextLink.url,
                    title = nextEpisode.title.ifBlank { channel.name },
                    poster = channel.logo,
                    season = nextEpisode.season ?: 0,
                    episode = nextEpisode.episode ?: 0,
                    episodeCount = schedule.episodes.size
                )
            } else null,
            externalSubtitles = link.subtitles,
            subtitle = episode.title.takeIf { it.isNotBlank() },
            title = channel.name,
        )
    }

    /** A playable link for [episode] now: the [attempt]-th best direct stream. */
    suspend fun pick(
        channel: LiveChannel,
        episode: SeriesEpisode,
        attempt: Int = 0,
        preferSubtitled: Boolean = true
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
            val subsDeferred = async {
                runCatching {
                    SubtitleRepository.fetchAddonSubtitles(parentType, episode.videoId)
                    withTimeoutOrNull(30_000L) {
                        SubtitleRepository.addonSubtitles.first { it.isNotEmpty() }
                    }
                }.getOrNull().orEmpty()
                    .mapNotNull { sub ->
                        sub.url.takeIf { it.startsWith("http://") || it.startsWith("https://") }
                            ?.let { StreamSubtitle(url = it, language = sub.language, name = sub.display) }
                    }
            }
            val streams = streamItems(parentType, episode)
            val links = playableLinks(streams, episode, attempt.coerceAtLeast(0), preferSubtitled)
            Log.i(
                "SeriesChannels",
                "pick ${channel.name} ${episode.videoId}: ${links.size} link(s), chosen subs=" +
                    (links.firstOrNull()?.subtitles?.size ?: -1) +
                    " quality=${links.firstOrNull()?.qualityScore}" +
                    " host=" + runCatching { java.net.URL(links.firstOrNull()?.url).host }.getOrNull()
            )
            if (links.isEmpty()) {
                throw SeriesLinkException(
                    getString(Res.string.live_tv_series_channel_no_stream, channel.name)
                )
            }
            val chosen = links[attempt.coerceAtLeast(0) % links.size]
            // The stream itself carries no subtitles: use the subtitle add-ons' for this episode.
            val finalLink = if (chosen.subtitles.isEmpty()) {
                val fetched = subsDeferred.await()
                if (fetched.isNotEmpty()) {
                    Log.i("SeriesChannels", "pick ${channel.name} ${episode.videoId}: loaded ${fetched.size} subtitle(s) from add-ons")
                    chosen.copy(subtitles = fetched)
                } else chosen
            } else chosen
            finalLink
        }
    }

    /**
     * Direct links from [streams], best first. (TV also resolves a few debrid candidates when no
     * direct link reaches the attempt or none carries subtitles; mobile does not yet.)
     */
    fun playableLinks(
        streams: List<StreamItem>,
        episode: SeriesEpisode,
        attempt: Int,
        preferSubtitled: Boolean = true
    ): List<Link> {
        val byQuality = compareByDescending<Link> { it.qualityScore }
        val comparator = if (preferSubtitled) {
            compareByDescending<Link> { it.subtitles.isNotEmpty() }.then(byQuality)
        } else byQuality
        return streams.mapNotNull { it.toLink(episode.durationMs) }.distinctBy { it.url }
            .sortedWith(comparator)
    }

    /** Every stream the add-ons and servers offer for [episode], within a short wait. */
    suspend fun streamItems(type: String, episode: SeriesEpisode): List<StreamItem> {
        val embedded = MetaDetailsRepository.findEmbeddedStreams(episode.videoId)
        if (embedded.any { it.playableDirectUrl?.startsWith("http") == true }) return embedded
        val videoId = episode.videoId
        val serverSources = ServerStreams.sources(type, videoId, episode.season, episode.episode, forceRefresh = false)
        val streamAddons = if (ServerStreams.isNativeRequest(videoId)) {
            emptyList()
        } else {
            AddonRepository.uiState.value.addons.enabledAddons().mapNotNull { addon ->
                val manifest = addon.manifest ?: return@mapNotNull null
                if (!manifest.supportsStream(type, videoId)) return@mapNotNull null
                InstalledStreamAddonTarget(
                    addonName = addon.displayTitle.ifBlank { manifest.name },
                    addonId = addon.streamAddonInstanceId(manifest.id),
                    manifest = manifest,
                )
            }
        }
        if (streamAddons.isEmpty() && serverSources.isEmpty()) return embedded
        val targets = StreamSearchTargets(
            type = type,
            videoId = videoId,
            season = episode.season,
            episode = episode.episode,
            streamAddons = streamAddons,
            serverSources = serverSources,
            pluginProviderGroups = emptyList(),
        )
        val collected = ArrayList<StreamItem>()
        try {
            withTimeoutOrNull(STREAM_WAIT_MS) {
                StreamSearchSessions.search(ProfileRepository.activeProfileId, targets, forceRefresh = false)
                    .collect { completion ->
                        when (completion) {
                            is StreamLoadCompletion.Addon -> collected += completion.group.streams
                            is StreamLoadCompletion.PluginScraper -> collected += completion.streams
                        }
                    }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            Log.w("SeriesChannels", "stream search failed for $videoId: ${failure.message}")
        }
        return embedded + collected
    }

    fun directLinks(streams: List<StreamItem>, durationMs: Long = 0L): List<Link> =
        streams.mapNotNull { it.toLink(durationMs) }.distinctBy { it.url }

    private fun StreamItem.toLink(durationMs: Long = 0L): Link? {
        val link = playableDirectUrl?.takeIf { it.startsWith("http://") || it.startsWith("https://") } ?: return null
        val headers = behaviorHints.proxyHeaders?.request ?: emptyMap()
        val subs = externalSubtitles.filter { it.url.startsWith("http://") || it.url.startsWith("https://") }
        return Link(link, headers, subs, resolutionScore(name, title, description, behaviorHints.videoSize, durationMs))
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
     * How welcome a stream's resolution is here: a sane 4K file first when the device can
     * actually decode 4K, then 1080p, 720p, unknown, SD — and an oversized/over-bitrate 4K
     * (or any 4K on a device without a 4K decoder) below 720p, since those are the files that
     * stutter against the playout clock. Unknown size/bitrate counts as sane.
     */
    private fun resolutionScore(
        name: String?,
        title: String?,
        description: String?,
        videoSize: Long?,
        durationMs: Long
    ): Int {
        val text = listOfNotNull(name, title, description).joinToString(" ").lowercase()
        val is4k = Regex("""\b2160p\b""").containsMatchIn(text) || Regex("""\b4k\b""").containsMatchIn(text) ||
            Regex("""\buhd\b""").containsMatchIn(text)
        if (is4k) {
            val sizeOk = videoSize == null || videoSize <= 0L || videoSize <= 8_000_000_000L
            val bitrateOk = if (videoSize != null && videoSize > 0L && durationMs > 0L) {
                videoSize * 8.0 / (durationMs / 1000.0) / 1_000_000.0 <= 25.0
            } else true
            return if (deviceCanDo4k() && sizeOk && bitrateOk) 110 else 40
        }
        return when {
            Regex("""\b1080p\b""").containsMatchIn(text) || Regex("""\bfhd\b""").containsMatchIn(text) ||
                text.contains("full hd") -> 100
            Regex("""\b720p\b""").containsMatchIn(text) -> 60
            Regex("""\b480p\b""").containsMatchIn(text) || Regex("""\bsd\b""").containsMatchIn(text) -> 30
            else -> 50
        }
    }

    /** The ids a series may already run under: its own id and its canonical (IMDb) id. */
    private fun seriesIdsFor(item: MetaPreview, imdbId: String?): Set<String> =
        setOfNotNull(canonicalId(item.id, imdbId), item.id, imdbId?.takeIf { it.startsWith("tt") })

    /** Whether [item] already runs as a series channel (from the loaded channels). */
    fun isSeriesChannelActive(context: Context, item: MetaPreview, imdbId: String?): Boolean {
        val ids = seriesIdsFor(item, imdbId)
        return LiveTv.get(context).store.displayChannels.value.any { ch ->
            isRef(ch.url) && decodeRef(ch.url)?.seriesId in ids
        } || CustomChannels.load(context.filesDir, LiveTv.get(context).profile.activeProfileId.value)
            .any { def -> def.entries.any { it.parentId in ids } }
    }

    /**
     * Adds [item] as a series channel, or takes it back out when it already runs as one.
     * Shows the usual notices. Returns true when a channel was added or removed.
     */
    suspend fun toggleSeriesChannel(
        context: Context,
        item: MetaPreview,
        imdbId: String?,
        posterOverride: String?
    ): Boolean {
        val repository = LiveTv.get(context).repository
        val ids = seriesIdsFor(item, imdbId)
        if (repository.hasSeriesChannel(ids)) {
            repository.removeSeriesChannel(ids)
            NuvioToastController.show(getString(Res.string.live_tv_series_channel_removed_notice, item.name))
            return true
        }
        val meta = try {
            MetaDetailsRepository.fetch(type = item.type, id = item.id)
                ?: ids.firstOrNull { it != item.id }?.let {
                    MetaDetailsRepository.fetch(type = item.type, id = it)
                }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            null
        }
        if (meta == null || meta.videos.none { it.available && it.id.isNotBlank() }) {
            NuvioToastController.show(getString(Res.string.live_tv_series_channel_no_episodes, item.name))
            return false
        }
        val added = runCatching {
            repository.addSeriesChannelFromMeta(meta, posterOverride ?: item.poster)
        }.getOrElse { error ->
            if (error is CancellationException) throw error
            Log.w("SeriesChannels", "addSeriesChannel failed for ${item.name}", error)
            false
        }
        NuvioToastController.show(
            getString(
                if (added) Res.string.live_tv_series_channel_added_notice
                else Res.string.live_tv_series_channel_failed_notice,
                item.name
            )
        )
        return added
    }

    suspend fun failureMessage(e: Throwable, channel: LiveChannel): String =
        (e as? SeriesLinkException)?.message
            ?: getString(Res.string.live_tv_series_channel_start_failed, channel.name)

    data class Ref(val anchorMs: Long, val type: String, val seriesId: String)

    /** A build-your-own channel's link parts: loop anchor and the channel definition's id. */
    data class CustomRef(val anchorMs: Long, val channelId: String)

    data class Link(
        val url: String,
        val headers: Map<String, String>,
        /** Subtitles the add-on offered with this stream (empty when it offered none). */
        val subtitles: List<StreamSubtitle> = emptyList(),
        /** Resolution welcome score (sane 4K highest on capable devices, else 1080p); see resolutionScore. */
        val qualityScore: Int = 50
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
