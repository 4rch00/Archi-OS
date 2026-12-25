package com.nuvio.app.music

import android.content.Context
import android.net.Uri
import android.os.Environment
import android.util.Log
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.DatabaseProvider
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSourceInputStream
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.TransferListener
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.CacheWriter
import androidx.media3.datasource.cache.ContentMetadataMutations
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.offline.DownloadRequest
import androidx.media3.exoplayer.source.LoadEventInfo
import androidx.media3.exoplayer.source.MediaLoadData
import com.nuvio.app.youtube.OneTubeStreamRefresh
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible

/**
 * Keeps songs from YouTube playing without a break. As soon as one starts, the whole of it is fetched in the background
 * into a store of its own, and after it the next one. YouTube can refuse a link about a minute in; here that comes to
 * light while there is still sound to play, and new links are put in place before the player gets there.
 *
 * The store is temporary: the songs heard longest ago make room for new ones. Downloads are kept elsewhere and are
 * never touched. Only YouTube's own addresses are fetched ahead; every other source streams as it always did.
 */
@UnstableApi
internal object MusicSongCache {
    private const val TAG = "MusicSongCache"
    private const val FOLDER = "NuvioSongCache"
    private const val PIECE = 1024L * 1024L
    /** Anything bigger (an hour-long mix) is only kept [AHEAD] bytes ahead of what is being heard. */
    private const val LONG_FILE = 48L * 1024 * 1024
    private const val AHEAD = 16L * 1024 * 1024
    private const val MAX_RENEWALS = 3
    private const val MAX_FAILURES = 6

    class Address(val uri: Uri, val headers: Map<String, String>)

    private class Part(val mediaId: String, val videoId: String, val key: String, val length: Long, var address: Address)

    /** The store of streamed sound; null when it could not be opened (streams then play straight from the network). */
    @Volatile
    var store: SimpleCache? = null
        private set

    @Volatile
    private var network: DataSource.Factory? = null

    /** How far (0 to 1) the song with this id has been played; 0 for one that is not playing. */
    @Volatile
    var playhead: (String) -> Float = { 0f }

    /** True while nothing may be fetched ahead of time (Data saver on mobile data). */
    @Volatile
    var paused: () -> Boolean = { false }

    fun open(context: Context, database: DatabaseProvider, maxBytes: Long, network: DataSource.Factory) {
        if (store != null) return
        val root = context.getExternalFilesDir(Environment.DIRECTORY_MUSIC) ?: File(context.filesDir, "Music")
        val folder = File(root, FOLDER).apply { mkdirs() }
        this.network = network
        store = runCatching { SimpleCache(folder, LeastRecentlyUsedCacheEvictor(maxBytes), database) }
            .onFailure { Log.w(TAG, "the song cache could not be opened: ${it.javaClass.simpleName}") }
            .getOrNull()
    }

    // ---- names: YouTube signs an address anew on every lookup, so sound is stored by song and format instead ----

    /** YouTube's own (changing) id in a stream address, to the song it belongs to. */
    private val songOfStream = ConcurrentHashMap<String, String>()

    /** The newest address of each stored name. */
    private val newest = ConcurrentHashMap<String, Address>()

    /** The names of each song's sound formats. */
    private val formatsOf = ConcurrentHashMap<String, List<String>>()

    /** Remembers which song [addresses], just looked up, belong to. */
    fun note(videoId: String, addresses: List<Uri>, headers: Map<String, String> = emptyMap()) {
        if (newest.size > 4_000) {
            songOfStream.clear()
            newest.clear()
            formatsOf.clear()
        }
        val names = ArrayList<String>()
        addresses.forEach { uri ->
            if (!uri.isHierarchical) return@forEach
            uri.getQueryParameter("id")?.let { songOfStream[it] = videoId }
            val name = youTubeKey(uri) ?: return@forEach
            newest[name] = Address(uri, headers)
            if (isSound(uri)) names += name
        }
        if (names.isNotEmpty()) formatsOf[videoId] = names
    }

    private fun isYouTube(uri: Uri) =
        uri.isHierarchical && (uri.host == "googlevideo.com" || uri.host?.endsWith(".googlevideo.com") == true)

    private fun isSound(uri: Uri) = uri.getQueryParameter("mime")?.startsWith("audio/") == true

    private fun lengthOf(uri: Uri): Long = uri.getQueryParameter("clen")?.toLongOrNull() ?: 0L

    /** The lasting name of a YouTube stream: the song, and what tells one of its formats from another. */
    fun youTubeKey(uri: Uri): String? {
        if (!isYouTube(uri)) return null
        val song = uri.getQueryParameter("id")?.let(songOfStream::get) ?: return null
        val length = lengthOf(uri).takeIf { it > 0L } ?: return null
        val format = uri.getQueryParameter("itag") ?: return null
        val version = uri.getQueryParameter("lmt") ?: return null
        return listOf("music:$song:yt", format, version, uri.getQueryParameter("xtags").orEmpty(), length).joinToString("|")
    }

    /**
     * The name [spec] is stored under. The player gives every part of a manifest its plain address as a name, so an
     * address that belongs to a known song is looked at before that.
     */
    fun keyOf(spec: DataSpec): String =
        spec.key?.takeIf { it.startsWith("music:") } ?: youTubeKey(spec.uri) ?: spec.key ?: spec.uri.toString()

    // ---- reading ----

    /** What the player reads through: a download first, then this store, then the network. */
    fun playerSource(downloads: SimpleCache, upstream: DataSource.Factory): DataSource.Factory {
        val stored = store?.let {
            CacheDataSource.Factory()
                .setCache(it)
                .setUpstreamDataSourceFactory(upstream)
                .setCacheKeyFactory(::keyOf)
                .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
        } ?: upstream
        val streams = DataSource.Factory { StreamSource(upstream.createDataSource(), stored.createDataSource()) }
        val all = CacheDataSource.Factory()
            .setCache(downloads)
            .setUpstreamDataSourceFactory(streams)
            .setCacheWriteDataSinkFactory(null)
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
        // Short ranges on the outside too: an open read holds its stretch of the file, and the fetching has to get in.
        return DataSource.Factory { MusicChunkedDataSource(all.createDataSource()) }
    }

    /**
     * Sends web streams through the store, on their newest address, and the rest (files on this device, the manifests
     * this app serves to itself, which must never come back with yesterday's links) straight to where they are.
     */
    private class StreamSource(private val direct: DataSource, private val stored: DataSource) : DataSource {
        private var active: DataSource? = null

        override fun addTransferListener(transferListener: TransferListener) {
            direct.addTransferListener(transferListener)
            stored.addTransferListener(transferListener)
        }

        override fun open(dataSpec: DataSpec): Long {
            val scheme = dataSpec.uri.scheme.orEmpty().lowercase()
            val web = scheme == "http" || scheme == "https"
            if ((!web && dataSpec.key == null) || dataSpec.uri.host == "127.0.0.1") {
                active = direct
                return direct.open(dataSpec)
            }
            active = stored
            val key = keyOf(dataSpec)
            val fresh = newest[key]?.takeIf { it.uri != dataSpec.uri } ?: return stored.open(dataSpec)
            return stored.open(
                dataSpec.buildUpon()
                    .setUri(fresh.uri)
                    .setKey(key)
                    .setHttpRequestHeaders(dataSpec.httpRequestHeaders + fresh.headers)
                    .build()
            )
        }

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int =
            checkNotNull(active).read(buffer, offset, length)

        override fun getUri(): Uri? = active?.uri

        override fun getResponseHeaders(): Map<String, List<String>> = active?.responseHeaders ?: emptyMap()

        override fun close() {
            val source = active
            active = null
            source?.close()
        }
    }

    // ---- fetching ----

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var current: Part? = null
    private var next: Part? = null
    private var job: Job? = null

    /**
     * Follows what [player] really loads, which says better than any guess which format has to be fetched. [isMain] is
     * false while the player only holds the next song.
     */
    fun follow(player: ExoPlayer, headers: () -> Map<String, String>, isMain: () -> Boolean) {
        player.addAnalyticsListener(object : AnalyticsListener {
            override fun onLoadStarted(
                eventTime: AnalyticsListener.EventTime,
                loadEventInfo: LoadEventInfo,
                mediaLoadData: MediaLoadData
            ) = seen(loadEventInfo)

            override fun onLoadCompleted(
                eventTime: AnalyticsListener.EventTime,
                loadEventInfo: LoadEventInfo,
                mediaLoadData: MediaLoadData
            ) = seen(loadEventInfo)

            private fun seen(info: LoadEventInfo) {
                val uri = info.dataSpec.uri
                if (!isYouTube(uri) || !isSound(uri)) return
                val length = lengthOf(uri).takeIf { it > 0L } ?: return
                val mediaId = player.currentMediaItem?.mediaId?.takeIf { it.isNotBlank() } ?: return
                val key = keyOf(info.dataSpec)
                val videoId = uri.getQueryParameter("id")?.let(songOfStream::get) ?: mediaId
                val part = Part(mediaId, videoId, key, length, newest[key] ?: Address(uri, headers()))
                if (isMain()) playing(part) else upNext(part)
            }
        })
    }

    @Synchronized
    private fun playing(part: Part) {
        val now = current
        // the same sound: only worth starting again when the fetching gave up and there are new links since
        if (now?.key == part.key && (job?.isActive == true || now.address.uri == part.address.uri)) return
        current = part
        if (next?.key == part.key) next = null
        restart()
    }

    @Synchronized
    private fun upNext(part: Part) {
        if (current?.key == part.key || next?.key == part.key) return
        next = part
        if (job?.isActive != true) restart()
    }

    /** Gets the next song ready from its looked-up links, in the format the current one plays in when it has it. */
    fun prepareNext(videoId: String, maxKbps: Int) {
        val options = formatsOf[videoId]?.mapNotNull { name -> newest[name]?.let { name to it } }.orEmpty()
        val like = synchronized(this) { current?.address?.uri?.getQueryParameter("itag") }
        val picked = pick(options.map { it.second.uri }, maxKbps, like) ?: return
        val (key, address) = options.first { it.second.uri == picked }
        upNext(Part(videoId, videoId, key, lengthOf(picked), address))
    }

    /** The format most likely to be played: never a dubbed or volume-levelled copy when there is a plain one. */
    internal fun pick(sounds: List<Uri>, maxKbps: Int, like: String?): Uri? {
        val plain = sounds.filter { uri ->
            val tags = uri.getQueryParameter("xtags").orEmpty()
            "dubbed" !in tags && "drc" !in tags
        }.ifEmpty { sounds }
        plain.firstOrNull { like != null && it.getQueryParameter("itag") == like }?.let { return it }
        return plain.filter { kbpsOf(it) <= maxKbps }.maxByOrNull(::kbpsOf) ?: plain.minByOrNull(::kbpsOf)
    }

    private fun kbpsOf(uri: Uri): Double {
        val seconds = uri.getQueryParameter("dur")?.toDoubleOrNull()?.takeIf { it > 0.0 } ?: return 0.0
        return lengthOf(uri) * 8 / seconds / 1000
    }

    /** Another song starts: what was being fetched for the last one is left as it is. */
    @Synchronized
    fun songChanged(mediaId: String) {
        if (current == null || current?.mediaId == mediaId) return
        current = null
        if (next?.mediaId != mediaId) next = null
        restart()
    }

    @Synchronized
    fun stop() {
        current = null
        next = null
        job?.cancel()
        job = null
    }

    @Synchronized
    private fun restart() {
        job?.cancel()
        job = scope.launch {
            synchronized(this@MusicSongCache) { current }?.let { fetch(it) }
            while (isActive) {
                val part = synchronized(this@MusicSongCache) { next } ?: break
                fetch(part)
                synchronized(this@MusicSongCache) { if (next === part) next = null }
            }
        }
    }

    /** The pieces of a file in the order they are needed: from what is being heard to the end, then what came before. */
    internal fun pieces(length: Long, from: Long): List<Long> {
        if (length <= 0L) return emptyList()
        val start = from.coerceIn(0L, length - 1) / PIECE * PIECE
        val ahead = generateSequence(start) { it + PIECE }.takeWhile { it < length }
        return if (length > LONG_FILE) ahead.takeWhile { it < start + AHEAD }.toList()
        else ahead.toList() + generateSequence(0L) { it + PIECE }.takeWhile { it < start }
    }

    private suspend fun fetch(part: Part) {
        val cache = store ?: return
        var renewals = 0
        var failures = 0
        // the player's own first read goes first
        delay(400)
        while (currentCoroutineContext().isActive) {
            if (paused()) {
                delay(10_000)
                continue
            }
            fun size(at: Long) = minOf(PIECE, part.length - at)
            val from = (playhead(part.mediaId).coerceIn(0f, 1f) * part.length).toLong()
            val missing = pieces(part.length, from).filter { !cache.isCached(part.key, it, size(it)) }
            if (missing.isEmpty()) {
                if (part.length > LONG_FILE) {
                    delay(5_000)
                    continue
                }
                runCatching {
                    cache.applyContentMetadataMutations(
                        part.key,
                        ContentMetadataMutations().also { ContentMetadataMutations.setContentLength(it, part.length) }
                    )
                }
                Log.i(TAG, "${part.videoId} is whole (${part.length / 1024} KB)")
                return
            }
            // a piece the player is reading right now is left to it, and looked at again later
            val at = missing.firstOrNull { !isTaken(cache, part.key, it, size(it)) }
            if (at == null) {
                delay(1_500)
                continue
            }
            try {
                runInterruptible(Dispatchers.IO) { write(cache, part, at, size(at)) }
                failures = 0
            } catch (error: Exception) {
                currentCoroutineContext().ensureActive()
                if (isRefused(error)) {
                    MusicTrace.note("cache", "links of ${part.videoId} refused at ${at / 1024} KB of ${part.length / 1024} KB")
                    if (renewals++ >= MAX_RENEWALS) {
                        MusicTrace.note("cache", "gave up on ${part.videoId}: every new link was refused")
                        return
                    }
                    if (!renew(part)) {
                        // there is still sound to play, so there is time to ask again
                        MusicTrace.note("cache", "no new links for ${part.videoId} in the same format yet")
                        delay(5_000L * renewals)
                    }
                } else {
                    if (++failures >= MAX_FAILURES) {
                        MusicTrace.note("cache", "gave up on ${part.videoId}: ${error.javaClass.simpleName}")
                        return
                    }
                    delay(2_000L * failures)
                }
            }
        }
    }

    private fun isTaken(cache: SimpleCache, key: String, at: Long, size: Long): Boolean {
        val span = cache.startReadWriteNonBlocking(key, at, size) ?: return true
        if (!span.isCached) cache.releaseHoleSpan(span)
        return false
    }

    private fun write(cache: SimpleCache, part: Part, at: Long, size: Long) {
        val factory = network ?: return
        val address = part.address
        val upstream = DataSource.Factory {
            val source = factory.createDataSource()
            if (source is HttpDataSource) address.headers.forEach { (name, value) -> source.setRequestProperty(name, value) }
            MusicChunkedDataSource(source)
        }
        val source = CacheDataSource.Factory()
            .setCache(cache)
            .setUpstreamDataSourceFactory(upstream)
            .createDataSourceForDownloading()
        val spec = DataSpec.Builder().setUri(address.uri).setPosition(at).setLength(size).setKey(part.key).build()
        CacheWriter(source, spec, null, null).cache()
    }

    private fun isRefused(error: Throwable): Boolean =
        generateSequence(error) { it.cause }.take(10)
            .filterIsInstance<HttpDataSource.InvalidResponseCodeException>()
            .any { it.responseCode == 403 || it.responseCode == 410 }

    /** New links for the same sound, from another of YouTube's clients. The player reads on with them too. */
    private fun renew(part: Part): Boolean {
        val old = part.address.uri
        // the player may have looked the song up again already
        newest[part.key]?.takeIf { it.uri != old }?.let {
            part.address = it
            return true
        }
        OneTubeStreamRefresh.refuseClientOf(part.videoId)
        MusicStreamResolver.forget(part.videoId)
        val stream = runCatching { MusicStreamResolver.resolve(part.videoId) }.getOrNull() ?: return false
        val direct = Uri.parse(stream.url)
        val fresh = newest[part.key]?.takeIf { it.uri != old }
            ?: Address(direct, stream.headers).takeIf { isYouTube(direct) && direct != old && lengthOf(direct) == part.length }
            ?: return false
        newest[part.key] = fresh
        part.address = fresh
        MusicTrace.note("cache", "new links for ${part.videoId}")
        return true
    }

    // ---- moving out of the downloads' store ----

    private val BaseUrl = Regex("<BaseURL[^>]*>\\s*(.*?)\\s*</BaseURL>", RegexOption.DOT_MATCHES_ALL)

    fun addressesIn(manifest: String): List<Uri> =
        BaseUrl.findAll(manifest).map { Uri.parse(it.groupValues[1].replace("&amp;", "&")) }.toList()

    /** What stays the same when an address is written down in another way. */
    private fun mark(uri: Uri): String? = runCatching {
        if (!isYouTube(uri)) null
        else listOf("id", "itag", "lmt", "clen", "xtags").joinToString("|") { uri.getQueryParameter(it).orEmpty() }
    }.getOrNull()

    /**
     * Streams used to be kept among the downloads. Everything in [downloads] that belongs to none of [requests] is
     * removed. When it is not certain what belongs to a download, nothing is. Returns whether it was done.
     */
    fun clearOldStreams(downloads: SimpleCache, requests: List<DownloadRequest>): Boolean = runCatching {
        val names = HashSet<String>()
        val marks = HashSet<String>()
        val stored = downloads.keys.toList()
        val storedMarks = stored.mapNotNullTo(HashSet()) { mark(Uri.parse(it)) }
        for (request in requests) {
            names += request.uri.toString()
            names += request.id
            request.customCacheKey?.let { names += it }
            val mime = request.mimeType.orEmpty().lowercase()
            val path = request.uri.path.orEmpty()
            if ("dash" in mime || path.endsWith(".mpd")) {
                val size = downloads.getCachedLength(request.uri.toString(), 0, Long.MAX_VALUE)
                if (size <= 0L) return false
                val source = CacheDataSource.Factory().setCache(downloads).createDataSource()
                val manifest = DataSourceInputStream(source, DataSpec(request.uri, 0, size)).use { it.readBytes() }.toString(Charsets.UTF_8)
                val own = addressesIn(manifest).mapNotNull(::mark)
                if (own.none { it in storedMarks }) return false
                marks += own
            } else if (!mime.startsWith("audio/")) {
                return false
            }
        }
        stored.filter { it !in names && mark(Uri.parse(it))?.let { m -> m in marks } != true }
            .forEach { downloads.removeResource(it) }
        true
    }.getOrDefault(false)
}
