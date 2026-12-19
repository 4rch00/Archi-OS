package com.nuvio.app.livetv.data

import com.nuvio.app.core.logging.InAppLogger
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
import com.nuvio.app.livetv.model.LiveChannel
import com.nuvio.app.livetv.model.PlaylistSource
import com.nuvio.app.livetv.platform.LiveTvFiles
import com.nuvio.app.livetv.platform.LiveTvSeries
import io.ktor.http.Url
import kotlin.concurrent.Volatile
import kotlin.time.Clock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.io.IOException
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.live_tv_series_channel_added_notice
import nuvio.composeapp.generated.resources.live_tv_series_channel_failed_notice
import nuvio.composeapp.generated.resources.live_tv_series_channel_no_episodes
import nuvio.composeapp.generated.resources.live_tv_series_channel_no_stream
import nuvio.composeapp.generated.resources.live_tv_series_channel_removed_notice
import nuvio.composeapp.generated.resources.live_tv_series_channel_start_failed
import org.jetbrains.compose.resources.getString

/**
 * Series turned into 24/7 Live TV channels, as on TV. A series channel's playlist link is a
 * placeholder (`series-ref:` + loop anchor, type and series id): it has no stream of its own.
 * Whoever plays it asks [SeriesSchedule] which episode is on now, then asks the add-ons for that
 * episode's stream ([pick]) and joins in at the loop offset. The episode order is saved beside
 * the channel's playlist file (see [scheduleFileName]); several series can share one playlist
 * (the aggregate [AGGREGATE_ID], whose entries are [Entry]s in its `seriesEntries` JSON).
 *
 * Mobile differences from TV: streams are asked through the shared stream search sessions
 * (add-ons and servers; plugin scrapers and debrid resolving are not used yet), and playback is
 * handed to the common player as a VOD request for the current episode (with the next slot as
 * its next-episode card) instead of TV's own playback controller — so there is no seek clamp to
 * the live playout point yet.
 */
object SeriesChannels {
    private const val TAG = "SeriesChannels"
    private const val STREAM_WAIT_MS = 20_000L

    const val AGGREGATE_ID = LiveTvSeries.AGGREGATE_ID
    const val AGGREGATE_NAME = LiveTvSeries.AGGREGATE_NAME

    fun isRef(url: String?): Boolean = LiveTvSeries.isRef(url)

    /** Any placeholder 24/7 link (a series channel's or a custom channel's): the player, guide
     *  and recording gates treat both alike, only the schedule behind them differs. */
    fun is24Ref(url: String?): Boolean = LiveTvSeries.is24Ref(url)

    /** The series' own id when it has an IMDb one, else the id it was asked by. */
    fun canonicalId(id: String, imdbId: String?): String = LiveTvSeries.canonicalId(id, imdbId)

    fun ref(anchorMs: Long, type: String, seriesId: String): String =
        LiveTvSeries.ref(anchorMs, type, seriesId)

    fun decodeRef(url: String?): Ref? =
        LiveTvSeries.decodeRef(url)?.let { Ref(it.anchorMs, it.type, it.seriesId) }

    /** A build-your-own channel link: [anchorMs] loop start and the custom channel's own id. */
    fun isCustomRef(url: String?): Boolean = LiveTvSeries.isCustomRef(url)

    fun customRef(anchorMs: Long, channelId: String): String =
        LiveTvSeries.customRef(anchorMs, channelId)

    fun decodeCustomRef(url: String?): CustomRef? =
        LiveTvSeries.decodeCustomRef(url)?.let { CustomRef(it.anchorMs, it.channelId) }

    /** The deterministic playlist id a series' schedule file is keyed by. */
    fun playlistIdFor(seriesId: String): String = LiveTvSeries.playlistIdFor(seriesId)

    fun entryIds(pl: PlaylistSource): Set<String> = LiveTvSeries.entryIds(pl)

    fun parseEntries(json: String): List<Entry> =
        LiveTvSeries.parseEntries(json).map { Entry(it.seriesId, it.type, it.anchorMs, it.name, it.poster) }

    fun withEntry(entriesJson: String, entry: Entry): String =
        LiveTvSeries.withEntry(entriesJson, entry.toPlatformEntry())

    fun withoutEntries(entriesJson: String, ids: Set<String>): String =
        LiveTvSeries.withoutEntries(entriesJson, ids)

    private fun Entry.toPlatformEntry(): LiveTvSeries.Entry =
        LiveTvSeries.Entry(seriesId, type, anchorMs, name, poster)

    /** The series' IMDb id from a series channel (its ref, else its key), or null. */
    fun imdbIdFor(channel: LiveChannel): String? {
        val candidate = decodeRef(channel.url)?.seriesId?.takeIf { it.isNotBlank() }
            ?: channel.key.substringAfter("|", "").substringBefore("|")
        return candidate?.substringBefore(':')?.takeIf { it.startsWith("tt") }
    }

    fun scheduleKeyFor(channel: LiveChannel): String = LiveTvSeries.scheduleKeyFor(channel)

    /** Schedule keys to try for a channel: its series key first, then its playlist's own id. */
    fun scheduleKeysFor(channel: LiveChannel): List<String> {
        val primary = scheduleKeyFor(channel)
        return if (primary == channel.sourceId) listOf(primary) else listOf(primary, channel.sourceId)
    }

    fun readScheduleFor(channel: LiveChannel): SeriesSchedule? {
        val keys = scheduleKeysFor(channel)
        val found = keys.firstNotNullOfOrNull { key -> readSchedule(key) }
        if (found == null) {
            val tried = keys.joinToString { key ->
                val name = scheduleFileName(key)
                val exists = LiveTvFiles.exists(name)
                "${name.substringAfterLast('/')} exists=$exists len=${if (exists) LiveTvFiles.length(name) else -1}"
            }
            InAppLogger.warn(TAG, "No schedule read for ${channel.name} (url=${channel.url.take(80)}): $tried")
        }
        return found
    }

    /** The schedule file's path relative to the Live TV data folder (inside `playlists/`). */
    fun scheduleFileName(playlistId: String): String = "playlists/$playlistId.series"

    fun writeSchedule(playlistId: String, schedule: SeriesSchedule) =
        LiveTvSeries.writeSchedule(scheduleFileName(playlistId), schedule)

    fun readSchedule(playlistId: String): SeriesSchedule? =
        LiveTvSeries.readSchedule(scheduleFileName(playlistId))

    fun writeScheduleText(schedule: SeriesSchedule): String = LiveTvSeries.writeScheduleText(schedule)

    fun readScheduleText(text: String): SeriesSchedule? = LiveTvSeries.readScheduleText(text)

    /** A language name or code ("English", "en-US", "español") as a short ISO code, or null. */
    fun normalizeLanguage(raw: String?): String? = LiveTvSeries.normalizeLanguage(raw)

    /** The episode order from a series' meta, in season/episode order on a loop from [anchorMs]. */
    fun scheduleFromMeta(meta: MetaDetails, anchorMs: Long): SeriesSchedule =
        LiveTvSeries.scheduleFromMeta(meta, anchorMs)

    /** A series' episode order from its addons' meta, or null when none answers in time. */
    suspend fun fetchSchedule(
        type: String,
        seriesId: String,
        anchorMs: Long
    ): SeriesSchedule? = LiveTvSeries.fetchSchedule(type, seriesId, anchorMs)

    fun playlistText(name: String, poster: String?, link: String): String =
        LiveTvSeries.playlistText(name, poster, link)

    fun entryText(name: String, poster: String?, link: String): String =
        LiveTvSeries.entryText(name, poster, link)

    /**
     * Resolves a series-channel play request to the episode on now: reads (or fetches) the
     * schedule, picks its stream and the next slot's, and joins in at the loop offset. Returns
     * the request unchanged when it is not a series channel, or null (after a toast) when the
     * channel cannot play right now. Wired into LiveTvHost.seriesResolve.
     */
    suspend fun resolve(
        request: LiveTvPlayRequest,
        store: LiveTvChannelStore,
        repository: LiveTvRepository
    ): LiveTvPlayRequest? {
        if (!is24Ref(request.url)) return request
        fun fail(message: String): LiveTvPlayRequest? {
            NuvioToastController.show(message)
            return null
        }
        val displayChannels = store.displayChannels.value
        val channel = displayChannels.firstOrNull { it.key == request.channelKey }
            ?: displayChannels.firstOrNull { it.url == request.url }
            ?: return fail(getString(Res.string.live_tv_series_channel_start_failed, request.title))
        val ref = decodeRef(channel.url)
        val customRef = decodeCustomRef(channel.url)
        if (ref == null && customRef == null) {
            return fail(getString(Res.string.live_tv_series_channel_start_failed, channel.name))
        }
        var schedule = repository.seriesScheduleFor(channel) ?: readScheduleFor(channel)
        if (schedule == null && customRef != null) {
            // Missing schedule file (fresh device from sync): rebuild it from the definition.
            schedule = CustomChannels.loadAll()
                .firstOrNull { it.id == customRef.channelId }
                ?.let { def -> CustomChannels.scheduleFor(def) }
                ?.also { rebuilt -> writeSchedule(scheduleKeyFor(channel), rebuilt) }
        }
        if (schedule == null && ref != null) {
            schedule = fetchSchedule(ref.type, ref.seriesId, ref.anchorMs)?.also { fetched ->
                writeSchedule(scheduleKeyFor(channel), fetched)
            }
        }
        if (schedule == null) {
            return fail(getString(Res.string.live_tv_series_channel_no_stream, channel.name))
        }
        var currentSlot = schedule.at(Clock.System.now().toEpochMilliseconds())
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
            InAppLogger.warn(TAG, "decode failed for ${channel.name}: url=${channel.url.take(64)} len=${channel.url.length}")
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
            val host = links.firstOrNull()?.url?.let { runCatching { Url(it).host }.getOrNull() }
            InAppLogger.info(
                TAG,
                "pick ${channel.name} ${episode.videoId}: ${links.size} link(s), chosen subs=" +
                    (links.firstOrNull()?.subtitles?.size ?: -1) +
                    " quality=${links.firstOrNull()?.qualityScore}" +
                    " host=$host"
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
                    InAppLogger.info(TAG, "pick ${channel.name} ${episode.videoId}: loaded ${fetched.size} subtitle(s) from add-ons")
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
        // Direct HTTP sources (PenguPlay-like): HD streams first, with 1080p ahead of 4K;
        // debrid/torrent links keep the previous ordering with subtitled links first when preferred.
        val comparator = Comparator<Link> { a, b ->
            val aHd = a.hdPreferred && a.qualityScore >= 70
            val bHd = b.hdPreferred && b.qualityScore >= 70
            var result = bHd.compareTo(aHd)
            if (result != 0) return@Comparator result
            if (aHd && bHd) {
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
            InAppLogger.warn(TAG, "stream search failed for $videoId: ${failure.message}")
        }
        return embedded + collected
    }

    fun directLinks(streams: List<StreamItem>, durationMs: Long = 0L): List<Link> =
        streams.mapNotNull { it.toLink(durationMs) }.distinctBy { it.url }

    private fun StreamItem.toLink(durationMs: Long = 0L): Link? {
        val link = playableDirectUrl?.takeIf { it.startsWith("http://") || it.startsWith("https://") } ?: return null
        val headers = behaviorHints.proxyHeaders?.request ?: emptyMap()
        val subs = externalSubtitles.filter { it.url.startsWith("http://") || it.url.startsWith("https://") }
        // Debrid/torrent links (resolved here or carrying a hash/client resolve) keep the old
        // ordering; direct HTTP links prefer HD/1080p far ahead of SD/unknown.
        val isDebrid = debridResolved || clientResolve != null || !infoHash.isNullOrBlank()
        val hdPreferred = !isDebrid
        return Link(
            link,
            headers,
            subs,
            resolutionScore(name, title, description, behaviorHints.videoSize, durationMs, hdPreferred),
            hdPreferred,
        )
    }

    /**
     * Platform probe for hardware 4K decoding (HEVC or AVC at 3840x2160), set by the Android host.
     * When unset (e.g. on iOS until a probe is wired) 4K counts as unsupported.
     */
    var device4kChecker: (() -> Boolean)? = null

    @Volatile private var device4kCache: Boolean? = null

    /** Whether this device has a hardware decoder that actually supports 3840x2160 (HEVC or AVC). */
    fun deviceCanDo4k(): Boolean {
        device4kCache?.let { return it }
        val ok = runCatching { device4kChecker?.invoke() ?: false }.getOrDefault(false)
        device4kCache = ok
        InAppLogger.info(TAG, "device 4K decode supported: $ok")
        return ok
    }

    /**
     * How welcome a stream's resolution is here. Direct HTTP sources ([hdPreferred]) rank 1080p
     * first, then a sane 4K file when the device can decode 4K, then 720p/HD, oversized/undecodable
     * 4K, unknown, then SD. Debrid/torrent links keep the old ordering: sane 4K first (on capable
     * devices), then 1080p, 720p, unknown, SD; oversized/bad 4K sits below 720p. Unknown
     * size/bitrate counts as sane.
     */
    private fun resolutionScore(
        name: String?,
        title: String?,
        description: String?,
        videoSize: Long?,
        durationMs: Long,
        hdPreferred: Boolean,
    ): Int {
        val text = listOfNotNull(name, title, description).joinToString(" ").lowercase()
        val sizeOk = videoSize == null || videoSize <= 0L || videoSize <= 8_000_000_000L
        val bitrateOk = if (videoSize != null && videoSize > 0L && durationMs > 0L) {
            videoSize * 8.0 / (durationMs / 1000.0) / 1_000_000.0 <= 25.0
        } else true
        val sane4k = deviceCanDo4k() && sizeOk && bitrateOk
        if (!hdPreferred) {
            val is4k = Regex("""\b2160p\b""").containsMatchIn(text) || Regex("""\b4k\b""").containsMatchIn(text) ||
                Regex("""\buhd\b""").containsMatchIn(text)
            if (is4k) return if (sane4k) 110 else 40
            return when {
                Regex("""\b1080p\b""").containsMatchIn(text) || Regex("""\bfhd\b""").containsMatchIn(text) ||
                    text.contains("full hd") -> 100
                Regex("""\b720p\b""").containsMatchIn(text) -> 60
                Regex("""\b480p\b""").containsMatchIn(text) || Regex("""\bsd\b""").containsMatchIn(text) -> 30
                else -> 50
            }
        }
        val text1080 = Regex("""(?<!\d)1080p""").containsMatchIn(text) ||
            Regex("""\b1080\b""").containsMatchIn(text) || Regex("""\bfhd\b""").containsMatchIn(text) ||
            text.contains("full hd")
        val text720 = Regex("""(?<!\d)720p""").containsMatchIn(text) ||
            Regex("""\b720\b""").containsMatchIn(text) || Regex("""\bhd\b""").containsMatchIn(text)
        val text4k = Regex("""(?<!\d)2160p""").containsMatchIn(text) || Regex("""\b2160\b""").containsMatchIn(text) ||
            Regex("""\b4k\b""").containsMatchIn(text) || Regex("""\buhd\b""").containsMatchIn(text)
        val textSd = Regex("""(?<!\d)480p""").containsMatchIn(text) || Regex("""\b480\b""").containsMatchIn(text) ||
            Regex("""\bsd\b""").containsMatchIn(text)
        return when {
            text1080 -> 120
            text4k -> if (sane4k) 110 else 70
            text720 -> 90
            textSd -> 20
            else -> 40
        }
    }

    /** The ids a series may already run under: its own id and its canonical (IMDb) id. */
    private fun seriesIdsFor(item: MetaPreview, imdbId: String?): Set<String> =
        setOfNotNull(canonicalId(item.id, imdbId), item.id, imdbId?.takeIf { it.startsWith("tt") })

    /** Whether [item] already runs as a series channel (from the loaded channels). */
    fun isSeriesChannelActive(
        store: LiveTvChannelStore,
        profile: LiveTvProfile,
        item: MetaPreview,
        imdbId: String?
    ): Boolean {
        val ids = seriesIdsFor(item, imdbId)
        return store.displayChannels.value.any { ch ->
            isRef(ch.url) && decodeRef(ch.url)?.seriesId in ids
        } || CustomChannels.load(profile.activeProfileId.value)
            .any { def -> def.entries.any { it.parentId in ids } }
    }

    /**
     * Adds [item] as a series channel, or takes it back out when it already runs as one.
     * Shows the usual notices. Returns true when a channel was added or removed.
     */
    suspend fun toggleSeriesChannel(
        repository: LiveTvRepository,
        item: MetaPreview,
        imdbId: String?,
        posterOverride: String?
    ): Boolean {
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
            InAppLogger.warn(TAG, "addSeriesChannel failed for ${item.name}: ${error.message}")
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
        /** Resolution welcome score (direct HTTP: 1080p highest; debrid: see resolutionScore). */
        val qualityScore: Int = 50,
        /** True for direct HTTP links (HD-first ranking); false for debrid/torrent links. */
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
