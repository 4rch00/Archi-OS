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

    /**
     * One question to one server, by way of the list of servers: a sign-in that was renewed on another device is taken
     * from the account then. Null: no answer, and why stands in [trouble].
     */
    private suspend fun <T> ask(connection: ServerConnection, question: suspend (MediaBrowserProvider, ServerSession) -> T): T? = withContext(Dispatchers.IO) {
        runCatching { ServerRepository.call(connection.id) { provider, now -> question(provider as MediaBrowserProvider, now) }.also { trouble.remove(connection.id) } }.onFailure {
            if (it is kotlinx.coroutines.CancellationException) throw it
            trouble[connection.id] = when ((it as? ServerException)?.failure) {
                ServerFailure.AUTH_REQUIRED -> "Die Anmeldung bei „${connection.name}“ ist abgelaufen. Melde dich dort einmal neu an."
                ServerFailure.FORBIDDEN -> "Dein Zugang darf das auf „${connection.name}“ nicht sehen."
                else -> "„${connection.name}“ antwortet gerade nicht."
            }
        }.getOrNull()
    }

    private fun query(kinds: String, limit: Int, fields: String?, more: Map<String, String?> = emptyMap()): Map<String, String?> =
        mapOf("includeItemTypes" to kinds, "recursive" to "true", "limit" to "$limit", "fields" to fields, "enableTotalRecordCount" to "false") + more

    /** What is wrong with which server; one that works is enough. */
    private val trouble = java.util.concurrent.ConcurrentHashMap<String, String>()
    /** Why there is no music round, in words for the page of the games. */
    @Volatile override var noSongs: String? = null
        private set
    @Volatile override var noFilms: String? = null
        private set

    /**
     * Only what nearly everybody knows is looked for, and artist by artist: a huge collection is never gone through as a
     * whole. What one artist has is handed on at once, so the round can start long before everything is there.
     */
    override suspend fun songs(known: Set<String>, progress: (Int) -> Unit, some: suspend (List<QuizSong>) -> Unit) {
        noSongs = null
        val all = servers().map { it.second.connection }
        if (all.isEmpty()) {
            noSongs = "Es ist noch kein Jellyfin oder Emby verbunden."
            return
        }
        val musical = all.filter { c -> withTimeoutOrNull(20_000) { ask(c) { provider, now -> provider.hasMusic(now) } } == true }
        if (musical.isEmpty()) {
            noSongs = all.firstNotNullOfOrNull { trouble[it.id] } ?: "Auf deinem Server liegt keine Musik, oder dein Zugang darf sie nicht sehen."
            return
        }
        progress(5)
        val names = QuizHits.artists.filter { it !in known }.shuffled().take(60)
        var there = 0
        for ((round, two) in names.chunked(2).withIndex()) {
            // Two dozen famous names and nobody of them: a collection of another kind.
            if (round == 12 && there == 0) break
            val found = coroutineScope { two.map { name -> async { musical.flatMap { songsOf(it, name) } } }.awaitAll().flatten() }
            there += found.size
            if (found.isNotEmpty()) some(found)
            progress(5 + (round + 1) * 2 * 95 / names.size)
        }
        if (there > 0) return
        // No famous names, or a server that does not know them that way: simply a part of it, without any order.
        musical.forEach { c ->
            withTimeoutOrNull(30_000) { ask(c) { provider, now -> provider.quizItems(now, query("Audio", 800, null)) } }?.let { list -> there += list.size; if (list.isNotEmpty()) some(list.map { song(c, it) }) }
        }
        if (there == 0) noSongs = musical.firstNotNullOfOrNull { trouble[it.id] } ?: "Dein Server hat Musik, liefert sie aber zu langsam."
    }

    private suspend fun songsOf(server: ServerConnection, artist: String): List<QuizSong> = withTimeoutOrNull(20_000) {
        val id = ask(server) { provider, now -> provider.artist(now, artist) } ?: return@withTimeoutOrNull null
        ask(server) { provider, now -> provider.quizItems(now, query("Audio", 300, null, mapOf("artistIds" to id, "enableImages" to "false", "enableUserData" to "false"))) }?.map { song(server, it) }
    }.orEmpty()

    private fun song(server: ServerConnection, song: QuizItem) =
        QuizSong(server.id, song.id, song.name, song.artists.firstOrNull() ?: song.albumArtist.orEmpty(), song.album.orEmpty(), song.year, ((song.ticks ?: 0L) / 10_000_000L).toInt())

    /** In four smaller pieces: that is easier for the server, and one can see how far it is. */
    override suspend fun films(progress: (Int) -> Unit): List<QuizFilm> {
        noFilms = null
        val all = servers().map { it.second.connection }
        val found = ArrayList<Pair<String, QuizItem>>()
        for (part in 1..4) {
            all.forEach { c ->
                withTimeoutOrNull(40_000) { ask(c) { provider, now -> provider.quizItems(now, query("Movie,Series", 50, "People,Overview,ProviderIds", mapOf("sortBy" to "Random"))) } }?.forEach { found += c.id to it }
            }
            progress(part * 25)
        }
        if (found.isEmpty()) noFilms = if (all.isEmpty()) "Es ist noch kein Jellyfin oder Emby verbunden." else all.firstNotNullOfOrNull { trouble[it.id] }
        return found.distinctBy { it.first + it.second.id }.filter { it.second.backdrops.isNotEmpty() }.map { (server, film) ->
            QuizFilm(
                server, film.id, film.name, film.year, film.type == "Series",
                film.people.filter { it.type == "Actor" && !it.name.isNullOrBlank() }.take(8).map { QuizActor(it.name.orEmpty(), it.role.orEmpty(), it.id.takeIf { _ -> it.image != null }) },
                film.people.filter { it.type == "Director" }.mapNotNull { it.name }, film.overview.orEmpty(),
                imdb = film.ids.orEmpty().entries.firstOrNull { it.key.equals("Imdb", ignoreCase = true) }?.value.orEmpty(),
            )
        }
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
                if (!clip.picture) noSongs = if (http.responseCode in 401..403) "Dein Zugang darf auf diesem Server keine Musik abspielen." else "Dein Server gibt die Musik nicht heraus (Antwort ${http.responseCode}). Der Betreiber muss das Umwandeln von Musik erlauben."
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
