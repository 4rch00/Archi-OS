package com.nuvio.app.features.iptv

import androidx.compose.runtime.mutableStateMapOf
import com.nuvio.app.core.storage.DesktopStorage
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URI
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

/**
 * Tries a few channels for some seconds each and says which work best. Providers count connections,
 * so a source is only ever tried one channel at a time, and never while one of its channels plays.
 */
internal object IptvStreamCheck {
    enum class Level { GOOD, FAIR, DEAD }

    data class Health(val level: Level, val startMs: Long, val height: Int?, val atMs: Long)

    /** Channel key -> what the last try found. */
    val results = mutableStateMapOf<String, Health>()

    /** Channels being tried right now. */
    val running = mutableStateMapOf<String, Boolean>()

    private const val KEEP_MS = 20 * 60_000L
    private const val WAIT_MS = 7_000
    private const val READ_MS = 2_500L
    private const val PAUSE_MS = 1_200L
    private const val AGENT = "VLC/3.0.20 LibVLC/3.0.20"
    private val store by lazy { DesktopStorage.store("nuvio_stream_health") }

    /** How often a channel broke off while you watched it. */
    fun breaks(key: String): Int = runCatching { store.getInt(key.hashCode().toString()) }.getOrNull() ?: 0

    fun noteBreak(key: String) {
        runCatching { store.putInt(key.hashCode().toString(), (breaks(key) + 1).coerceAtMost(9)) }
        results[key] = Health(Level.DEAD, 0, null, System.currentTimeMillis())
    }

    fun known(key: String, now: Long = System.currentTimeMillis()): Health? =
        results[key]?.takeIf { now - it.atMs < KEEP_MS }

    /** An add-on's streams come from open addresses; any other source counts who is connected. */
    internal fun mayTry(channel: LiveChannel, playing: LiveChannel?): Boolean =
        channel.addonManifestUrl != null || playing == null || playing.addonManifestUrl != null || channel.sourceId != playing.sourceId

    /** Tries [channels] in their order. Stops when the caller's scope ends (another game, a channel was started). */
    suspend fun run(channels: List<LiveChannel>, playing: LiveChannel?) = coroutineScope {
        val gate = Semaphore(3)
        // A read does not notice that the check was called off: cut its connection, the provider's
        // only free place may be needed for the channel that was just started.
        val cutter = launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                awaitCancellation()
            } finally {
                connections.keys.forEach { runCatching { it.disconnect() } }
            }
        }
        val tries = channels.filter { it.key != playing?.key && mayTry(it, playing) && known(it.key) == null }
            .groupBy { it.sourceId }.values.map { own ->
                launch(Dispatchers.IO) {
                    own.forEachIndexed { index, channel ->
                        // The provider needs a moment to notice that the last connection is gone.
                        if (index > 0) delay(PAUSE_MS)
                        gate.withPermit {
                            running[channel.key] = true
                            try {
                                results[channel.key] = tryOne(channel)
                            } finally {
                                running.remove(channel.key)
                            }
                        }
                    }
                }
            }
        tries.joinAll()
        cutter.cancel()
    }

    private val connections = java.util.concurrent.ConcurrentHashMap<HttpURLConnection, Boolean>()

    private suspend fun tryOne(channel: LiveChannel): Health = withContext(Dispatchers.IO) {
        val started = System.currentTimeMillis()
        try {
            val url = IptvStreamLinks.resolve(channel) ?: return@withContext Health(Level.DEAD, 0, null, started)
            // Only plain web streams can be tried; anything else stays without a verdict of "dead".
            if (!url.startsWith("http", ignoreCase = true)) return@withContext Health(Level.FAIR, 0, null, started)
            measure(url, channel.headers)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Health(Level.DEAD, System.currentTimeMillis() - started, null, System.currentTimeMillis())
        }
    }

    private class Part(val bytes: ByteArray, val firstMs: Long, val totalMs: Long, val url: String)

    private fun measure(url: String, headers: Map<String, String>): Health {
        val first = fetch(url, headers)
        if (first.bytes.isEmpty()) return Health(Level.DEAD, first.firstMs, null, System.currentTimeMillis())
        val text = first.bytes.decodeToString(0, minOf(first.bytes.size, 64)).trimStart('\uFEFF', ' ', '\n', '\r')
        if (!text.startsWith("#EXTM3U")) {
            if (text.startsWith("<")) return Health(Level.DEAD, first.firstMs, null, System.currentTimeMillis())
            // A live stream comes at the speed it plays: enough for a picture, or hardly anything.
            val kbps = first.bytes.size * 8L / first.totalMs.coerceAtLeast(1)
            return Health(judge(first.firstMs, kbps >= 1_200), first.firstMs, null, System.currentTimeMillis())
        }
        var list = first.bytes.decodeToString()
        var base = first.url
        var height: Int? = null
        bestVariant(list)?.let { (link, tall) ->
            height = tall
            val media = fetch(URI(base).resolve(link).toString(), headers)
            list = media.bytes.decodeToString()
            base = media.url
        }
        val (seconds, segment) = lastSegment(list) ?: return Health(Level.DEAD, first.firstMs, height, System.currentTimeMillis())
        val part = fetch(URI(base).resolve(segment).toString(), headers, whole = true)
        if (part.bytes.isEmpty()) return Health(Level.DEAD, first.firstMs, height, System.currentTimeMillis())
        // A piece must arrive clearly faster than it plays, or the picture stops again and again.
        val quick = part.totalMs < seconds * 1000 * 0.6
        return Health(judge(first.firstMs, quick), first.firstMs, height, System.currentTimeMillis())
    }

    internal fun judge(startMs: Long, quick: Boolean): Level = if (quick && startMs < 3_500) Level.GOOD else Level.FAIR

    /** The tallest version in a master playlist: its link and height. */
    internal fun bestVariant(list: String): Pair<String, Int?>? {
        val lines = list.lines().map { it.trim() }
        return lines.mapIndexedNotNull { i, line ->
            if (!line.startsWith("#EXT-X-STREAM-INF")) return@mapIndexedNotNull null
            val link = lines.drop(i + 1).firstOrNull { it.isNotBlank() && !it.startsWith("#") } ?: return@mapIndexedNotNull null
            val height = Regex("""RESOLUTION=\d+x(\d+)""").find(line)?.groupValues?.get(1)?.toIntOrNull()
            val speed = Regex("""[:,]BANDWIDTH=(\d+)""").find(line)?.groupValues?.get(1)?.toLongOrNull() ?: 0L
            Triple(link, height, speed)
        }.maxWithOrNull(compareBy({ it.second ?: 0 }, { it.third }))?.let { it.first to it.second }
    }

    /** The newest piece in a media playlist: its length in seconds and link. */
    internal fun lastSegment(list: String): Pair<Double, String>? {
        val lines = list.lines().map { it.trim() }
        val at = lines.indexOfLast { it.startsWith("#EXTINF:") }
        if (at < 0) return null
        val link = lines.drop(at + 1).firstOrNull { it.isNotBlank() && !it.startsWith("#") } ?: return null
        return (lines[at].removePrefix("#EXTINF:").substringBefore(',').toDoubleOrNull() ?: 6.0) to link
    }

    private fun fetch(url: String, headers: Map<String, String>, whole: Boolean = false): Part {
        val started = System.currentTimeMillis()
        var address = url
        repeat(6) {
            val connection = URI(address).toURL().openConnection() as HttpURLConnection
            connections[connection] = true
            try {
                connection.instanceFollowRedirects = false
                connection.connectTimeout = WAIT_MS
                connection.readTimeout = WAIT_MS
                connection.setRequestProperty("User-Agent", AGENT)
                headers.forEach { (name, value) -> if (name != CencKeyHeader) connection.setRequestProperty(name, value) }
                val code = connection.responseCode
                if (code in 300..399) {
                    address = URI(address).resolve(connection.getHeaderField("Location") ?: return Part(ByteArray(0), 0, 0, address)).toString()
                    return@repeat
                }
                if (code !in 200..299) return Part(ByteArray(0), System.currentTimeMillis() - started, 0, address)
                val out = ByteArrayOutputStream()
                val buffer = ByteArray(32 * 1024)
                var firstAt = 0L
                connection.inputStream.use { input ->
                    while (true) {
                        val n = input.read(buffer)
                        if (n < 0) break
                        val now = System.currentTimeMillis()
                        if (firstAt == 0L) firstAt = now
                        out.write(buffer, 0, n)
                        if (out.size() > 12_000_000) break
                        if (now - firstAt > (if (whole) WAIT_MS.toLong() else READ_MS)) break
                    }
                }
                val end = System.currentTimeMillis()
                return Part(out.toByteArray(), (if (firstAt == 0L) end else firstAt) - started, end - (if (whole) started else firstAt), address)
            } finally {
                connections.remove(connection)
                connection.disconnect()
            }
        }
        return Part(ByteArray(0), 0, 0, address)
    }

    /** Good ones first, dead ones last; among equals fewer breaks, then the order they had. */
    fun sorted(channels: List<LiveChannel>): List<LiveChannel> = channels.sortedWith(
        compareBy({ rank(known(it.key)?.level) }, { breaks(it.key) }),
    )

    internal fun rank(level: Level?): Int = when (level) {
        Level.GOOD -> 0
        Level.FAIR -> 1
        null -> 1
        Level.DEAD -> 2
    }
}
