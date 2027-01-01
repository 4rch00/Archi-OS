package com.nuvio.app.features.servers

import com.nuvio.app.features.servers.mediabrowser.MediaBrowserProvider
import com.nuvio.app.features.servers.mediabrowser.QuizItem
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import com.nuvio.app.features.games.QuizActor
import com.nuvio.app.features.games.QuizFilm
import com.nuvio.app.features.games.QuizHits
import com.nuvio.app.features.games.QuizSong
import com.nuvio.app.features.games.QuizSongSource
import com.nuvio.app.features.games.SongClip
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.SourceDataLine
import javazoom.jl.decoder.Bitstream
import javazoom.jl.decoder.Decoder
import javazoom.jl.decoder.SampleBuffer
import kotlin.concurrent.thread

/** Songs, stills and faces for the quiz, straight from the household's own Jellyfin or Emby. */
internal class ServerQuiz() : QuizSongSource {
    private fun servers(): List<Pair<MediaBrowserProvider, ServerSession>> {
        val all = ServerRepository
        all.ensureLoaded()
        return all.enabledConnections().mapNotNull { c ->
            val provider = all.provider(c) as? MediaBrowserProvider ?: return@mapNotNull null
            all.session(c.id)?.let { provider to it }
        }
    }

    private suspend fun items(kinds: String, limit: Int, fields: String?, more: Map<String, String> = emptyMap()): List<Pair<String, QuizItem>> = withContext(Dispatchers.IO) {
        servers().flatMap { (provider, session) ->
            runCatching {
                provider.quizItems(
                    session,
                    mapOf("includeItemTypes" to kinds, "recursive" to "true", "sortBy" to "Random", "limit" to "$limit", "fields" to fields, "enableTotalRecordCount" to "false") + more,
                )
            }.onFailure {
                if (it is kotlinx.coroutines.CancellationException) throw it
                trouble = "Dein Server antwortet gerade nicht."
            }.getOrDefault(emptyList()).map { session.connection.id to it }
        }
    }

    /** Why there is no music round, in words for the page of the games. */
    @Volatile override var trouble: String? = null
        private set

    /** Only what nearly everybody knows is looked for: in a huge collection a song by chance is one nobody has ever heard, and asking for one takes the server far too long. */
    override suspend fun songs(): List<QuizSong> {
        val found = java.util.Collections.synchronizedList(ArrayList<Pair<String, QuizItem>>())
        fun songs() = synchronized(found) { found.toList() }.distinctBy { it.second.id }.map { (server, song) ->
            QuizSong(server, song.id, song.name, song.artists.firstOrNull() ?: song.albumArtist.orEmpty(), song.album.orEmpty(), song.year, ((song.ticks ?: 0L) / 10_000_000L).toInt())
        }
        trouble = null
        if (servers().isEmpty()) {
            trouble = "Es ist noch kein Jellyfin oder Emby verbunden."
            return emptyList()
        }
        for ((round, some) in QuizHits.artists.shuffled().chunked(6).withIndex()) {
            // Two dozen famous names and not one song: a collection of another kind, the rest of the list would only take time.
            if (round == 4 && found.isEmpty()) break
            coroutineScope {
                some.map { artist -> async { withTimeoutOrNull(9_000) { items("Audio", 150, null, mapOf("artists" to artist)) }?.let(found::addAll) } }.awaitAll()
            }
            if (QuizHits.known(songs()).size >= 120) break
        }
        // A small collection, or one without proper names: simply a good part of it.
        if (QuizHits.known(songs()).size < 30) withTimeoutOrNull(20_000) { items("Audio", 1_500, null) }?.let(found::addAll)
        if (found.isEmpty() && trouble == null) trouble = "Auf deinem Server liegt keine Musik, oder dein Zugang darf sie nicht sehen."
        return songs()
    }

    override suspend fun films(): List<QuizFilm> = items("Movie,Series", 200, "People,Overview,ProviderIds").filter { it.second.backdrops.isNotEmpty() }.map { (server, film) ->
        QuizFilm(
            server, film.id, film.name, film.year, film.type == "Series",
            film.people.filter { it.type == "Actor" && !it.name.isNullOrBlank() }.take(8).map { QuizActor(it.name.orEmpty(), it.role.orEmpty(), it.id.takeIf { _ -> it.image != null }) },
            film.people.filter { it.type == "Director" }.mapNotNull { it.name }, film.overview.orEmpty(),
            imdb = film.ids.orEmpty().entries.firstOrNull { it.key.equals("Imdb", ignoreCase = true) }?.value.orEmpty(),
        )
    }

    override suspend fun fetch(clip: SongClip): ByteArray? = withContext(Dispatchers.IO) {
        val (provider, session) = servers().firstOrNull { it.second.connection.id == clip.source } ?: return@withContext null
        val tries = if (clip.picture) {
            // A film has a wide still, a person only a portrait.
            listOf("/Items/${clip.id}/Images/Backdrop/0", "/Items/${clip.id}/Images/Primary").map { it to mapOf("maxWidth" to "1280", "quality" to "85") }
        } else {
            listOf(
                "/Audio/${clip.id}/stream.mp3" to mapOf(
                    "static" to "false", "audioCodec" to "mp3", "audioBitRate" to "128000", "maxAudioChannels" to "2",
                    "startTimeTicks" to "${clip.from * 10_000_000L}", "playSessionId" to "quiz${System.nanoTime()}",
                ),
                // The way every player asks for music; some servers only know this one.
                "/Audio/${clip.id}/universal" to mapOf(
                    "container" to "mp3", "audioCodec" to "mp3", "transcodingContainer" to "mp3", "transcodingProtocol" to "http",
                    "maxStreamingBitrate" to "140000", "startTimeTicks" to "${clip.from * 10_000_000L}", "deviceId" to "quiz", "playSessionId" to "quiz${System.nanoTime()}",
                ),
                "/Audio/${clip.id}/stream" to mapOf("static" to "true"),
            )
        }
        tries.firstNotNullOfOrNull { (path, query) ->
            val (address, signIn) = provider.quizFile(session, path, query)
            read(address, signIn, clip, whole = !clip.picture && "static" in query && query["static"] == "true")
        }
    }

    private fun read(address: String, signIn: Pair<String, String>, clip: SongClip, whole: Boolean): ByteArray? = runCatching {
        val http = URL(address).openConnection() as HttpURLConnection
        try {
            http.connectTimeout = 6_000
            http.readTimeout = 10_000
            http.setRequestProperty(signIn.first, signIn.second)
            if (http.responseCode != 200) {
                if (!clip.picture) trouble = if (http.responseCode in 401..403) "Dein Zugang darf auf diesem Server keine Musik abspielen." else "Dein Server gibt die Musik nicht heraus (Antwort ${http.responseCode}). Der Betreiber muss das Umwandeln von Musik erlauben."
                return null
            }
            // Only the piece that is played; closing ends the work of the server too.
            var most = if (clip.picture) 4_000_000 else ((clip.seconds * clip.speed + 3) * 16_000).toInt()
            val needed = most
            // The file as it is: larger for the same time, and often with a cover in front of the music.
            if (whole) most = ((clip.seconds * clip.speed + 3) * 40_000).toInt()
            val out = java.io.ByteArrayOutputStream()
            val part = ByteArray(16_384)
            var cover = -1
            http.inputStream.use { input ->
                while (out.size() < most) {
                    val n = input.read(part)
                    if (n < 0) break
                    out.write(part, 0, n)
                    if (whole && cover < 0 && out.size() >= 10) {
                        cover = out.toByteArray().let { if (it[0] == 'I'.code.toByte() && it[1] == 'D'.code.toByte()) 10 + (it[6].toInt() shl 21) + (it[7].toInt() shl 14) + (it[8].toInt() shl 7) + it[9].toInt() else 0 }.coerceIn(0, 10_000_000)
                        most += cover
                    }
                }
            }
            out.toByteArray().let { if (cover in 1..<it.size) it.copyOfRange(cover, it.size) else it }.takeIf {
                if (clip.picture) it.size > 2_000
                // A piece that broke off on the way would stop in the middle of the question.
                else it.size > needed * 7 / 10 && (it[0] == 'I'.code.toByte() && it[1] == 'D'.code.toByte() || it[0] == 0xFF.toByte() && it[1].toInt() and 0xE0 == 0xE0)
            }
        } finally {
            http.disconnect()
        }
    }.getOrNull()

    @Volatile private var turn = 0

    override fun play(sound: ByteArray, clip: SongClip) {
        val mine = ++turn
        thread(isDaemon = true, name = "quiz-song") {
            // A short taste ends, everything else goes round until the next question.
            runCatching { while (once(sound, clip, mine) && turn == mine && clip.seconds >= 10) Unit }
        }
    }

    /** false: there was nothing in it to hear. */
    private fun once(sound: ByteArray, clip: SongClip, mine: Int): Boolean {
        val stream = Bitstream(sound.inputStream())
        val decoder = Decoder()
        var line: SourceDataLine? = null
        var left = 0L
        try {
            while (turn == mine) {
                val header = stream.readFrame() ?: break
                val frame = decoder.decodeFrame(header, stream) as SampleBuffer
                val out = line ?: open(frame, clip.speed).also {
                    line = it
                    left = (clip.seconds * it.format.sampleRate).toLong() * frame.channelCount
                }
                val n = minOf(frame.bufferLength.toLong(), left).toInt()
                val bytes = ByteArray(n * 2)
                for (i in 0 until n) {
                    val v = (frame.buffer[i] * 0.8f).toInt()
                    bytes[2 * i] = v.toByte()
                    bytes[2 * i + 1] = (v shr 8).toByte()
                }
                out.write(bytes, 0, bytes.size)
                left -= n
                stream.closeFrame()
                if (left <= 0) break
            }
            if (turn == mine) line?.drain()
            return line != null
        } finally {
            line?.run { stop(); flush(); close() }
            stream.close()
        }
    }

    /** Another speed is simply another rate; a sound card that cannot do it plays at the normal one. */
    private fun open(frame: SampleBuffer, speed: Float): SourceDataLine {
        fun at(rate: Float): SourceDataLine {
            val format = AudioFormat(rate, 16, frame.channelCount, true, false)
            return AudioSystem.getSourceDataLine(format).apply { open(format, (rate / 4).toInt() * format.frameSize); start() }
        }
        return runCatching { at(frame.sampleFrequency * speed) }.getOrElse { at(frame.sampleFrequency.toFloat()) }
    }

    override fun stop() {
        turn++
    }
}
